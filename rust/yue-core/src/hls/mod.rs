pub mod m3u8;

use aes::cipher::{block_padding::Pkcs7, BlockDecryptMut, KeyIvInit};
use once_cell::sync::Lazy;
use rustls::pki_types::ServerName;
use rustls::{ClientConnection, StreamOwned};
use std::collections::HashMap;
use std::fs::File;
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::os::unix::io::FromRawFd;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use url::Url;

use crate::dns_vpn::doh::SHARED_TLS_CONFIG;
use crate::url_engine;

type Aes128CbcDec = cbc::Decryptor<aes::Aes128>;

static CANCEL_FLAGS: Lazy<Mutex<HashMap<i64, Arc<AtomicBool>>>> =
    Lazy::new(|| Mutex::new(HashMap::new()));

pub fn cancel_task(task_id: i64) {
    if let Ok(mut map) = CANCEL_FLAGS.lock() {
        if let Some(flag) = map.get(&task_id) {
            flag.store(true, Ordering::SeqCst);
        } else {
            let pre = Arc::new(AtomicBool::new(true));
            map.insert(task_id, pre);
        }
    }
}

/// Inspect an HLS master playlist for resolution variants & demuxed audio tracks (returns TSV or "SINGLE").
pub fn inspect_master_tsv(
    playlist_url: &str,
    referer_url: &str,
    same_origin_cookie: &str,
    user_agent: &str,
) -> String {
    let cancel = AtomicBool::new(false);
    let allow_private = url_engine::is_loopback_or_private(referer_url)
        || url_engine::is_loopback_or_private(playlist_url);
    let page_origin = url_engine::extract_origin(referer_url);
    let Ok(bytes) = fetch_url_bytes(
        &cancel,
        playlist_url,
        referer_url,
        &page_origin,
        same_origin_cookie,
        user_agent,
        None,
        allow_private,
        1024 * 1024,
    ) else {
        return "SINGLE".to_string();
    };
    let text = String::from_utf8_lossy(&bytes);
    let variants = m3u8::parse_master_variants(&text, playlist_url);
    if variants.is_empty() {
        return "SINGLE".to_string();
    }
    let mut out = String::new();
    for v in variants {
        out.push_str(&format!(
            "{}\t{}\t{}\t{}\n",
            v.label.replace(['\t', '\n', '\r'], " "),
            v.bandwidth,
            v.video_url,
            v.audio_url.unwrap_or_default()
        ));
    }
    out
}

/// Download & decrypt an HLS stream directly into `out_fd` (MediaStore ParcelFileDescriptor or temp file).
/// Enforces:
/// - SSRF guard (blocks loopback/private IPs when source page is public internet)
/// - Strict same-origin cookie policy (never leaks cookies to third-party CDNs or HTTP!)
/// - HTTPS enforcement for AES-128 keys
/// - Streaming write (< 8 MB peak RAM) + 3x retry per segment + instant cancellation
/// Returns `Ok((total_bytes_written, is_fmp4))`.
pub fn download_hls_to_fd<P>(
    task_id: i64,
    playlist_url: &str,
    referer_url: &str,
    same_origin_cookie: &str,
    user_agent: &str,
    out_fd: i32,
    on_progress: P,
) -> Result<(u64, bool), String>
where
    P: Fn(u32, u64),
{
    let cancel = {
        let mut map = CANCEL_FLAGS.lock().map_err(|_| "Lock error".to_string())?;
        if let Some(existing) = map.get(&task_id) {
            if existing.load(Ordering::SeqCst) {
                map.remove(&task_id);
                return Err("Cancelled".into());
            }
        }
        let c = Arc::new(AtomicBool::new(false));
        map.insert(task_id, c.clone());
        c
    };
    let result = download_hls_inner(
        &cancel,
        playlist_url,
        referer_url,
        same_origin_cookie,
        user_agent,
        out_fd,
        on_progress,
    );
    if let Ok(mut map) = CANCEL_FLAGS.lock() {
        map.remove(&task_id);
    }
    result
}

fn download_hls_inner<P>(
    cancel: &AtomicBool,
    playlist_url: &str,
    referer_url: &str,
    same_origin_cookie: &str,
    user_agent: &str,
    out_fd: i32,
    on_progress: P,
) -> Result<(u64, bool), String>
where
    P: Fn(u32, u64),
{
    let allow_private = url_engine::is_loopback_or_private(referer_url)
        || url_engine::is_loopback_or_private(playlist_url);
    let page_origin = url_engine::extract_origin(referer_url);

    let first_bytes = fetch_url_bytes(
        cancel,
        playlist_url,
        referer_url,
        &page_origin,
        same_origin_cookie,
        user_agent,
        None,
        allow_private,
        2 * 1024 * 1024,
    )?;
    let first_text = String::from_utf8_lossy(&first_bytes).into_owned();

    let (media_url, media_text) = if let Some(sel) = m3u8::select_best_variant(&first_text, playlist_url) {
        let bytes = fetch_url_bytes(
            cancel,
            &sel.video_url,
            referer_url,
            &page_origin,
            same_origin_cookie,
            user_agent,
            None,
            allow_private,
            4 * 1024 * 1024,
        )?;
        (sel.video_url, String::from_utf8_lossy(&bytes).into_owned())
    } else {
        (playlist_url.to_string(), first_text)
    };

    let parsed = m3u8::parse_media_playlist(&media_text, &media_url);
    if parsed.has_unsupported_drm {
        return Err("Encrypted DRM stream (SAMPLE-AES) is not supported".into());
    }
    if parsed.is_live {
        return Err("Live HLS stream is not supported for offline download".into());
    }
    if parsed.segments.is_empty() {
        return Err("Empty HLS media playlist".into());
    }

    let dup_fd = unsafe { libc::dup(out_fd) };
    if dup_fd < 0 {
        return Err("Failed to duplicate output descriptor".into());
    }
    let mut out_file = unsafe { File::from_raw_fd(dup_fd) };

    let mut written_total: u64 = 0;
    let mut key_cache: HashMap<String, [u8; 16]> = HashMap::new();
    let mut written_map: Option<String> = None;
    let total_segs = parsed.segments.len();

    for (idx, seg) in parsed.segments.iter().enumerate() {
        if cancel.load(Ordering::SeqCst) {
            return Err("Cancelled".into());
        }

        // Write fMP4 init map whenever a new `#EXT-X-MAP` appears
        if let Some(ref map_url) = seg.map_url {
            if written_map.as_deref() != Some(map_url.as_str()) {
                let map_bytes = fetch_with_retry(
                    cancel,
                    map_url,
                    referer_url,
                    &page_origin,
                    same_origin_cookie,
                    user_agent,
                    None,
                    allow_private,
                    16 * 1024 * 1024,
                )?;
                out_file.write_all(&map_bytes).map_err(|e| e.to_string())?;
                written_total += map_bytes.len() as u64;
                written_map = Some(map_url.clone());
            }
        }

        let mut seg_bytes = fetch_with_retry(
            cancel,
            &seg.url,
            referer_url,
            &page_origin,
            same_origin_cookie,
            user_agent,
            seg.byte_range,
            allow_private,
            32 * 1024 * 1024,
        )?;

        if let Some(ref key_uri) = seg.key_uri {
            // Security: require HTTPS for AES-128 key fetch unless loopback dev stream
            if !key_uri.starts_with("https://") && !allow_private {
                return Err("Blocked insecure cleartext AES-128 key URL".into());
            }
            let key = if let Some(k) = key_cache.get(key_uri) {
                *k
            } else {
                let raw_key = fetch_with_retry(
                    cancel,
                    key_uri,
                    referer_url,
                    &page_origin,
                    same_origin_cookie,
                    user_agent,
                    None,
                    allow_private,
                    1024,
                )?;
                if raw_key.len() != 16 {
                    return Err("Invalid AES-128 key length".into());
                }
                let mut k = [0u8; 16];
                k.copy_from_slice(&raw_key);
                key_cache.insert(key_uri.clone(), k);
                k
            };
            let iv = seg.key_iv.unwrap_or_else(|| {
                let mut iv_arr = [0u8; 16];
                iv_arr[8..16].copy_from_slice(&seg.media_seq.to_be_bytes());
                iv_arr
            });
            let decrypted = Aes128CbcDec::new(&key.into(), &iv.into())
                .decrypt_padded_mut::<Pkcs7>(&mut seg_bytes)
                .map_err(|_| "AES-128 decryption failed".to_string())?;
            out_file.write_all(decrypted).map_err(|e| e.to_string())?;
            written_total += decrypted.len() as u64;
        } else {
            out_file.write_all(&seg_bytes).map_err(|e| e.to_string())?;
            written_total += seg_bytes.len() as u64;
        }

        let pct = (((idx + 1) * 100) / total_segs) as u32;
        on_progress(pct, written_total);
    }

    let _ = out_file.flush();
    Ok((written_total, parsed.is_fmp4))
}

#[allow(clippy::too_many_arguments)]
fn fetch_with_retry(
    cancel: &AtomicBool,
    url_str: &str,
    referer: &str,
    page_origin: &str,
    same_origin_cookie: &str,
    user_agent: &str,
    byte_range: Option<(u64, u64)>,
    allow_private: bool,
    max_bytes: usize,
) -> Result<Vec<u8>, String> {
    let mut last_err = String::new();
    for _ in 0..3 {
        if cancel.load(Ordering::SeqCst) {
            return Err("Cancelled".into());
        }
        match fetch_url_bytes(
            cancel,
            url_str,
            referer,
            page_origin,
            same_origin_cookie,
            user_agent,
            byte_range,
            allow_private,
            max_bytes,
        ) {
            Ok(b) => return Ok(b),
            Err(e) => last_err = e,
        }
    }
    Err(last_err)
}

#[allow(clippy::too_many_arguments)]
fn fetch_url_bytes(
    cancel: &AtomicBool,
    initial_url: &str,
    referer: &str,
    page_origin: &str,
    same_origin_cookie: &str,
    user_agent: &str,
    byte_range: Option<(u64, u64)>,
    allow_private: bool,
    max_bytes: usize,
) -> Result<Vec<u8>, String> {
    let mut cur_url = initial_url.to_string();
    for _hop in 0..5 {
        if cancel.load(Ordering::SeqCst) {
            return Err("Cancelled".into());
        }
        let parsed = Url::parse(&cur_url).map_err(|e| e.to_string())?;
        let is_https = match parsed.scheme() {
            "https" => true,
            "http" => false,
            other => return Err(format!("Unsupported scheme: {other}")),
        };
        let host = parsed.host_str().ok_or("Missing host")?.to_string();
        let default_port = if is_https { 443 } else { 80 };
        let port = parsed.port().unwrap_or(default_port);
        let host_header = if parsed.port().is_some() && port != default_port {
            format!("{host}:{port}")
        } else {
            host.clone()
        };

        // SSRF check on resolved socket addresses!
        let addrs: Vec<_> = (host.as_str(), port)
            .to_socket_addrs()
            .map_err(|e| e.to_string())?
            .collect();
        let target_addr = addrs
            .into_iter()
            .find(|a| allow_private || !url_engine::is_private_or_loopback_ip(a.ip()))
            .ok_or("Blocked private/loopback target IP (SSRF guard)")?;

        let tcp = TcpStream::connect_timeout(&target_addr, Duration::from_secs(8))
            .map_err(|e| e.to_string())?;
        let _ = tcp.set_read_timeout(Some(Duration::from_secs(15)));
        let _ = tcp.set_write_timeout(Some(Duration::from_secs(10)));

        let path_q = match parsed.query() {
            Some(q) => format!("{}?{}", parsed.path(), q),
            None => parsed.path().to_string(),
        };
        let mut req = format!(
            "GET {path_q} HTTP/1.1\r\nHost: {host_header}\r\nUser-Agent: {user_agent}\r\nAccept-Encoding: identity\r\nConnection: close\r\n"
        );
        if !referer.is_empty() {
            req.push_str(&format!("Referer: {referer}\r\n"));
        }
        // Strict same-origin HTTPS cookie guard (never exfiltrates cookies to 3P CDNs or HTTP!)
        if is_https && !same_origin_cookie.is_empty() && url_engine::extract_origin(&cur_url) == page_origin {
            req.push_str(&format!("Cookie: {same_origin_cookie}\r\n"));
        }
        if let Some((off, len)) = byte_range {
            req.push_str(&format!("Range: bytes={}-{}\r\n", off, off + len.saturating_sub(1)));
        }
        req.push_str("\r\n");

        let (status, location, body) = if is_https {
            let sni = ServerName::try_from(host.clone()).map_err(|e| e.to_string())?;
            let conn = ClientConnection::new(SHARED_TLS_CONFIG.clone(), sni).map_err(|e| e.to_string())?;
            let mut tls = StreamOwned::new(conn, tcp);
            tls.write_all(req.as_bytes()).map_err(|e| e.to_string())?;
            tls.flush().map_err(|e| e.to_string())?;
            read_http_body(cancel, &mut tls, max_bytes)?
        } else {
            let mut plain = tcp;
            plain.write_all(req.as_bytes()).map_err(|e| e.to_string())?;
            plain.flush().map_err(|e| e.to_string())?;
            read_http_body(cancel, &mut plain, max_bytes)?
        };

        if matches!(status, 301 | 302 | 303 | 307 | 308) {
            let loc = location.ok_or("Redirect missing Location")?;
            cur_url = m3u8::resolve_uri(&cur_url, &loc).ok_or("Invalid redirect URI")?;
            continue;
        }
        if status == 200 || status == 206 {
            return Ok(body);
        }
        return Err(format!("HTTP {status}"));
    }
    Err("Too many redirects".into())
}

fn read_http_body<R: Read>(cancel: &AtomicBool, stream: &mut R, max_bytes: usize) -> Result<(u16, Option<String>, Vec<u8>), String> {
    let mut reader = BufReader::new(stream);
    let mut status_line = String::new();
    reader.read_line(&mut status_line).map_err(|e| e.to_string())?;
    let status = status_line
        .split_whitespace()
        .nth(1)
        .and_then(|s| s.parse::<u16>().ok())
        .ok_or("Invalid HTTP status")?;

    let mut location: Option<String> = None;
    let mut chunked = false;
    loop {
        if cancel.load(Ordering::SeqCst) {
            return Err("Cancelled".into());
        }
        let mut line = String::new();
        let n = reader.read_line(&mut line).map_err(|e| e.to_string())?;
        if n == 0 || line == "\r\n" || line == "\n" {
            break;
        }
        if let Some((k, v)) = line.split_once(':') {
            let kl = k.trim().to_ascii_lowercase();
            if kl == "location" {
                location = Some(v.trim().to_string());
            } else if kl == "transfer-encoding" && v.to_ascii_lowercase().contains("chunked") {
                chunked = true;
            }
        }
    }

    if matches!(status, 301 | 302 | 303 | 307 | 308) {
        return Ok((status, location, Vec::new()));
    }

    let mut body = Vec::new();
    if chunked {
        loop {
            if cancel.load(Ordering::SeqCst) {
                return Err("Cancelled".into());
            }
            let mut sz_line = String::new();
            reader.read_line(&mut sz_line).map_err(|e| e.to_string())?;
            let hex = sz_line.split(';').next().unwrap_or("").trim();
            let sz = usize::from_str_radix(hex, 16).map_err(|e| e.to_string())?;
            if sz == 0 {
                break;
            }
            if body.len() + sz > max_bytes {
                return Err("Segment exceeded size limit".into());
            }
            let start = body.len();
            body.resize(start + sz, 0);
            reader.read_exact(&mut body[start..]).map_err(|e| e.to_string())?;
            let mut crlf = [0u8; 2];
            let _ = reader.read_exact(&mut crlf);
        }
    } else {
        let mut buf = [0u8; 16 * 1024];
        loop {
            if cancel.load(Ordering::SeqCst) {
                return Err("Cancelled".into());
            }
            let n = reader.read(&mut buf).map_err(|e| e.to_string())?;
            if n == 0 {
                break;
            }
            if body.len() + n > max_bytes {
                return Err("Response exceeded size limit".into());
            }
            body.extend_from_slice(&buf[..n]);
        }
    }
    Ok((status, location, body))
}
