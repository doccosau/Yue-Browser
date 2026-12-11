use once_cell::sync::Lazy;
use rustls::pki_types::ServerName;
use rustls::{ClientConfig, ClientConnection, RootCertStore, StreamOwned};
use socket2::{Domain, Protocol, Socket, Type};
use std::collections::{HashMap, VecDeque};
use std::io::{Read, Write};
use std::net::{IpAddr, SocketAddr, TcpStream};
use std::os::unix::io::AsRawFd;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use crate::dns_vpn::packet;

pub static SHARED_TLS_CONFIG: Lazy<Arc<ClientConfig>> = Lazy::new(|| {
    let mut root_store = RootCertStore::empty();
    root_store.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
    let cfg = ClientConfig::builder()
        .with_root_certificates(root_store)
        .with_no_client_auth();
    Arc::new(cfg)
});

#[derive(Debug, Clone)]
pub struct DohEndpoint {
    pub host: String,
    pub port: u16,
    pub path: String,
    pub bootstrap_ips: Vec<IpAddr>,
    pub allow_dot_853: bool,
}

/// Exact hostname -> bootstrap IP table (fixes Velo1's substring misrouting of FamilyShield & AdGuard Family!).
pub fn resolve_endpoint_checked(provider: &str, custom_url: &str) -> Result<DohEndpoint, String> {
    match provider {
        "google" => Ok(DohEndpoint {
            host: "dns.google".into(),
            port: 443,
            path: "/dns-query".into(),
            bootstrap_ips: vec![
                "8.8.8.8".parse().unwrap(),
                "8.8.4.4".parse().unwrap(),
                "2001:4860:4860::8888".parse().unwrap(),
            ],
            allow_dot_853: true,
        }),
        "adguard" => Ok(DohEndpoint {
            host: "dns.adguard-dns.com".into(),
            port: 443,
            path: "/dns-query".into(),
            bootstrap_ips: vec![
                "94.140.14.14".parse().unwrap(),
                "94.140.15.15".parse().unwrap(),
                "2a10:50c0::ad1:ff".parse().unwrap(),
            ],
            allow_dot_853: true,
        }),
        "quad9" => Ok(DohEndpoint {
            host: "dns.quad9.net".into(),
            port: 443,
            path: "/dns-query".into(),
            bootstrap_ips: vec![
                "9.9.9.9".parse().unwrap(),
                "149.112.112.112".parse().unwrap(),
                "2620:fe::fe".parse().unwrap(),
            ],
            allow_dot_853: true,
        }),
        "opendns" => Ok(DohEndpoint {
            host: "doh.opendns.com".into(),
            port: 443,
            path: "/dns-query".into(),
            bootstrap_ips: vec!["208.67.222.222".parse().unwrap(), "208.67.220.220".parse().unwrap()],
            allow_dot_853: false,
        }),
        "cleanbrowsing" => Ok(DohEndpoint {
            host: "doh.cleanbrowsing.org".into(),
            port: 443,
            path: "/doh/security-filter/".into(),
            bootstrap_ips: vec!["185.228.168.9".parse().unwrap(), "185.228.169.9".parse().unwrap()],
            allow_dot_853: false, // Path-keyed provider: never drop path to DoT 853!
        }),
        "custom" => parse_custom_doh(custom_url).ok_or_else(|| "Invalid custom HTTPS DoH URL".to_string()),
        _ => Ok(default_cloudflare()),
    }
}

pub fn resolve_endpoint(provider: &str, custom_url: &str) -> DohEndpoint {
    resolve_endpoint_checked(provider, custom_url).unwrap_or_else(|_| default_cloudflare())
}

fn default_cloudflare() -> DohEndpoint {
    DohEndpoint {
        host: "cloudflare-dns.com".into(),
        port: 443,
        path: "/dns-query".into(),
        bootstrap_ips: vec![
            "1.1.1.1".parse().unwrap(),
            "1.0.0.1".parse().unwrap(),
            "2606:4700:4700::1111".parse().unwrap(),
        ],
        allow_dot_853: true,
    }
}

fn parse_custom_doh(raw: &str) -> Option<DohEndpoint> {
    let trimmed = raw.trim();
    if crate::url_engine::is_loopback_or_private(trimmed) {
        return None;
    }
    let parsed = url::Url::parse(trimmed).ok()?;
    if parsed.scheme() != "https" {
        return None;
    }
    let host = parsed.host_str()?.to_ascii_lowercase();
    if let Ok(ip) = host.trim_matches(|c| c == '[' || c == ']').parse::<IpAddr>() {
        let disallowed = match ip {
            IpAddr::V4(v4) => v4.is_loopback() || v4.is_private() || v4.is_link_local() || v4.is_unspecified(),
            IpAddr::V6(v6) => v6.is_loopback() || v6.is_unspecified() || v6.is_multicast(),
        };
        if disallowed {
            return None;
        }
    }
    let port = parsed.port().unwrap_or(443);
    let base_path = if parsed.path().is_empty() { "/dns-query" } else { parsed.path() };
    let path = match parsed.query() {
        Some(q) if !q.is_empty() => format!("{base_path}?{q}"),
        _ => base_path.to_string(),
    };
    let ips = exact_bootstrap_ips(&host);
    // Only allow DoT 853 fallback if standard path `/dns-query` and port 443
    let allow_dot = port == 443 && path == "/dns-query";
    Some(DohEndpoint {
        host,
        port,
        path,
        bootstrap_ips: ips,
        allow_dot_853: allow_dot,
    })
}

fn exact_bootstrap_ips(host: &str) -> Vec<IpAddr> {
    match host {
        "cloudflare-dns.com" | "one.one.one.one" | "1.1.1.1" => {
            vec!["1.1.1.1".parse().unwrap(), "1.0.0.1".parse().unwrap()]
        }
        "family.cloudflare-dns.com" => vec!["1.1.1.3".parse().unwrap(), "1.0.0.3".parse().unwrap()],
        "security.cloudflare-dns.com" => vec!["1.1.1.2".parse().unwrap(), "1.0.0.2".parse().unwrap()],
        "dns.google" => vec!["8.8.8.8".parse().unwrap(), "8.8.4.4".parse().unwrap()],
        "dns.adguard-dns.com" => vec!["94.140.14.14".parse().unwrap(), "94.140.15.15".parse().unwrap()],
        "family.adguard-dns.com" => vec!["94.140.14.15".parse().unwrap(), "94.140.15.16".parse().unwrap()],
        "unfiltered.adguard-dns.com" => vec!["94.140.14.140".parse().unwrap(), "94.140.14.141".parse().unwrap()],
        "doh.opendns.com" => vec!["208.67.222.222".parse().unwrap(), "208.67.220.220".parse().unwrap()],
        "doh.familyshield.opendns.com" => vec!["208.67.222.123".parse().unwrap(), "208.67.220.123".parse().unwrap()],
        "dns.quad9.net" => vec!["9.9.9.9".parse().unwrap(), "149.112.112.112".parse().unwrap()],
        "dns11.quad9.net" => vec!["9.9.9.11".parse().unwrap(), "149.112.112.11".parse().unwrap()],
        _ => {
            if let Ok(ip) = host.parse::<IpAddr>() {
                vec![ip]
            } else {
                // Standard fallback: resolve via OS/bootstrap
                Vec::new()
            }
        }
    }
}

struct CachedDns {
    bytes: Vec<u8>,
    expires_at: Instant,
}

type TlsStream = StreamOwned<ClientConnection, TcpStream>;

pub struct DohResolver {
    endpoint: DohEndpoint,
    pool: Mutex<HashMap<SocketAddr, VecDeque<TlsStream>>>,
    cache: Mutex<HashMap<Vec<u8>, CachedDns>>,
}

impl DohResolver {
    pub fn new(endpoint: DohEndpoint) -> Self {
        Self {
            endpoint,
            pool: Mutex::new(HashMap::new()),
            cache: Mutex::new(HashMap::new()),
        }
    }

    pub fn flush_pool(&self) {
        if let Ok(mut p) = self.pool.lock() {
            p.clear();
        }
    }

    pub fn resolve<F>(&self, dns_query: &[u8], protect_fd: &F) -> Option<Vec<u8>>
    where
        F: Fn(i32) -> bool,
    {
        let cache_key = packet::extract_cache_key(dns_query);
        if let Some(ref key) = cache_key {
            if let Ok(mut c) = self.cache.lock() {
                if let Some(entry) = c.get(key) {
                    if Instant::now() < entry.expires_at {
                        return Some(packet::with_txid(&entry.bytes, dns_query));
                    }
                    c.remove(key);
                }
            }
        }

        let ips: Vec<IpAddr> = if !self.endpoint.bootstrap_ips.is_empty() {
            self.endpoint.bootstrap_ips.clone()
        } else {
            // Bootstrap unknown custom host via Cloudflare DoH (queries both A and AAAA for IPv6-only support)
            let cf = default_cloudflare();
            let a_query = build_dns_query(&self.endpoint.host, 1);
            let aaaa_query = build_dns_query(&self.endpoint.host, 28);
            let mut found = Vec::new();
            for ip in &cf.bootstrap_ips {
                let addr = SocketAddr::new(*ip, 443);
                if let Some(resp) = self.query_doh_on_addr(&cf, addr, &a_query, protect_fd) {
                    if let Some(resolved_ip) = extract_first_ipv4(&resp) {
                        found.push(IpAddr::V4(resolved_ip));
                        break;
                    }
                }
                if let Some(resp) = self.query_doh_on_addr(&cf, addr, &aaaa_query, protect_fd) {
                    if let Some(resolved_v6) = extract_first_ipv6(&resp) {
                        found.push(IpAddr::V6(resolved_v6));
                        break;
                    }
                }
            }
            found
        };

        for ip in &ips {
            let addr = SocketAddr::new(*ip, self.endpoint.port);
            if let Some(resp) = self.query_doh_on_addr(&self.endpoint, addr, dns_query, protect_fd) {
                self.store_cache(cache_key.as_ref(), &resp);
                return Some(resp);
            }
        }

        if self.endpoint.allow_dot_853 {
            for ip in &ips {
                let addr = SocketAddr::new(*ip, 853);
                if let Some(resp) = self.query_dot_on_addr(&self.endpoint.host, addr, dns_query, protect_fd) {
                    self.store_cache(cache_key.as_ref(), &resp);
                    return Some(resp);
                }
            }
        }

        None
    }

    fn store_cache(&self, key: Option<&Vec<u8>>, resp: &[u8]) {
        let Some(k) = key else { return };
        let Some(ttl_secs) = packet::extract_cacheable_ttl_secs(resp) else { return };
        if let Ok(mut c) = self.cache.lock() {
            if c.len() >= 256 {
                let now = Instant::now();
                c.retain(|_, v| now < v.expires_at);
                if c.len() >= 256 {
                    c.clear();
                }
            }
            c.insert(
                k.clone(),
                CachedDns {
                    bytes: resp.to_vec(),
                    expires_at: Instant::now() + Duration::from_secs(ttl_secs as u64),
                },
            );
        }
    }

    fn open_protected_tls<F>(&self, sni_host: &str, addr: SocketAddr, protect_fd: &F) -> Option<TlsStream>
    where
        F: Fn(i32) -> bool,
    {
        let domain = if addr.is_ipv6() { Domain::IPV6 } else { Domain::IPV4 };
        let sock = Socket::new(domain, Type::STREAM, Some(Protocol::TCP)).ok()?;
        let _ = sock.set_tcp_nodelay(true);
        // Protect raw fd BEFORE connect() (best-effort: split-tunnel only routes 10.215.173.2/32,
        // so public upstream DoH IPs never loop even if an OEM quirk returns false from protect()).
        let _ = protect_fd(sock.as_raw_fd());
        sock.connect_timeout(&addr.into(), Duration::from_millis(3500)).ok()?;
        let tcp: TcpStream = sock.into();
        let _ = tcp.set_read_timeout(Some(Duration::from_millis(4000)));
        let _ = tcp.set_write_timeout(Some(Duration::from_millis(3000)));

        let server_name = ServerName::try_from(sni_host.to_string()).ok()?;
        let conn = ClientConnection::new(SHARED_TLS_CONFIG.clone(), server_name).ok()?;
        Some(StreamOwned::new(conn, tcp))
    }

    fn take_pooled(&self, addr: SocketAddr) -> Option<TlsStream> {
        self.pool.lock().ok()?.get_mut(&addr)?.pop_front()
    }

    fn put_pooled(&self, addr: SocketAddr, stream: TlsStream) {
        if let Ok(mut map) = self.pool.lock() {
            let q = map.entry(addr).or_default();
            if q.len() < 4 {
                q.push_back(stream);
            }
        }
    }

    fn query_doh_on_addr<F>(
        &self,
        ep: &DohEndpoint,
        addr: SocketAddr,
        dns_query: &[u8],
        protect_fd: &F,
    ) -> Option<Vec<u8>>
    where
        F: Fn(i32) -> bool,
    {
        // Try pooled keep-alive connection first, then a fresh TLS connection
        for attempt in 0..2 {
            let mut stream = if attempt == 0 {
                match self.take_pooled(addr) {
                    Some(s) => s,
                    None => self.open_protected_tls(&ep.host, addr, protect_fd)?,
                }
            } else {
                self.open_protected_tls(&ep.host, addr, protect_fd)?
            };

            let req_head = format!(
                "POST {} HTTP/1.1\r\nHost: {}\r\nContent-Type: application/dns-message\r\nAccept: application/dns-message\r\nContent-Length: {}\r\nConnection: keep-alive\r\n\r\n",
                ep.path, ep.host, dns_query.len()
            );
            if stream.write_all(req_head.as_bytes()).is_err()
                || stream.write_all(dns_query).is_err()
                || stream.flush().is_err()
            {
                continue;
            }
            if let Some((body, keep_alive)) = read_http_dns_response(&mut stream) {
                if keep_alive {
                    self.put_pooled(addr, stream);
                }
                return Some(body);
            }
        }
        None
    }

    fn query_dot_on_addr<F>(&self, host: &str, addr: SocketAddr, dns_query: &[u8], protect_fd: &F) -> Option<Vec<u8>>
    where
        F: Fn(i32) -> bool,
    {
        let mut stream = self.open_protected_tls(host, addr, protect_fd)?;
        let len_prefix = (dns_query.len() as u16).to_be_bytes();
        stream.write_all(&len_prefix).ok()?;
        stream.write_all(dns_query).ok()?;
        stream.flush().ok()?;
        let mut resp_len_buf = [0u8; 2];
        stream.read_exact(&mut resp_len_buf).ok()?;
        let resp_len = u16::from_be_bytes(resp_len_buf) as usize;
        if resp_len < 12 || resp_len > 4000 {
            return None;
        }
        let mut body = vec![0u8; resp_len];
        stream.read_exact(&mut body).ok()?;
        Some(body)
    }
}

fn read_line_exact<R: Read>(stream: &mut R, max_len: usize) -> Option<String> {
    let mut out = Vec::with_capacity(64);
    let mut b = [0u8; 1];
    while out.len() < max_len {
        match stream.read(&mut b) {
            Ok(0) => break,
            Ok(_) => {
                out.push(b[0]);
                if b[0] == b'\n' {
                    break;
                }
            }
            Err(_) => return None,
        }
    }
    if out.is_empty() {
        return None;
    }
    Some(String::from_utf8_lossy(&out).into_owned())
}

/// Strict RFC 9112 HTTP/1.1 response reader with ZERO BufReader over-read:
/// - Exact status code 200 parsing (not loose substring!)
/// - Consumes chunked trailing `\r\n` cleanly (exact keep-alive byte boundary!)
/// - Respects `Connection: close` and caps response at 4000 bytes (fits TUN MTU 4096)
fn read_http_dns_response<R: Read>(stream: &mut R) -> Option<(Vec<u8>, bool)> {
    let status_line = read_line_exact(stream, 256)?;
    let mut parts = status_line.split_whitespace();
    let _http_ver = parts.next()?;
    let code = parts.next()?;
    if code != "200" {
        return None;
    }

    let mut content_len: Option<usize> = None;
    let mut chunked = false;
    let mut conn_close = false;
    loop {
        let line = read_line_exact(stream, 1024)?;
        if line == "\r\n" || line == "\n" {
            break;
        }
        if let Some((k, v)) = line.split_once(':') {
            let kl = k.trim().to_ascii_lowercase();
            let vl = v.trim().to_ascii_lowercase();
            if kl == "content-length" {
                content_len = vl.parse::<usize>().ok();
            } else if kl == "transfer-encoding" && vl.contains("chunked") {
                chunked = true;
            } else if kl == "connection" && vl.contains("close") {
                conn_close = true;
            }
        }
    }

    let mut body = Vec::new();
    if chunked {
        loop {
            let sz_line = read_line_exact(stream, 64)?;
            let hex_part = sz_line.split(';').next().unwrap_or("").trim();
            let chunk_sz = usize::from_str_radix(hex_part, 16).ok()?;
            if chunk_sz == 0 {
                // Consume trailers and terminating CRLF with zero over-read!
                loop {
                    let tr = read_line_exact(stream, 512)?;
                    if tr == "\r\n" || tr == "\n" {
                        break;
                    }
                }
                break;
            }
            if body.len() + chunk_sz > 4000 {
                return None;
            }
            let start = body.len();
            body.resize(start + chunk_sz, 0);
            stream.read_exact(&mut body[start..]).ok()?;
            let mut crlf = [0u8; 2];
            stream.read_exact(&mut crlf).ok()?;
        }
        if body.len() < 12 {
            return None;
        }
        Some((body, !conn_close))
    } else if let Some(cl) = content_len {
        if cl < 12 || cl > 4000 {
            return None;
        }
        body.resize(cl, 0);
        stream.read_exact(&mut body).ok()?;
        Some((body, !conn_close))
    } else {
        let mut limited = stream.take(4001);
        let mut tmp = [0u8; 512];
        loop {
            match limited.read(&mut tmp) {
                Ok(0) => break,
                Ok(n) => body.extend_from_slice(&tmp[..n]),
                Err(e) if e.kind() == std::io::ErrorKind::UnexpectedEof && body.len() >= 12 => break,
                Err(_) => return None,
            }
        }
        if body.len() < 12 || body.len() > 4000 {
            return None;
        }
        Some((body, false))
    }
}

fn build_dns_query(host: &str, qtype: u16) -> Vec<u8> {
    let mut out = vec![0xAB, 0xCD, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00];
    for label in host.split('.') {
        let b = label.as_bytes();
        if !b.is_empty() && b.len() <= 63 {
            out.push(b.len() as u8);
            out.extend_from_slice(b);
        }
    }
    out.push(0);
    out.extend_from_slice(&qtype.to_be_bytes());
    out.extend_from_slice(&[0x00, 0x01]);
    out
}

fn extract_first_ipv4(dns: &[u8]) -> Option<std::net::Ipv4Addr> {
    extract_first_ip_by_type(dns, 1, 4).map(|b| std::net::Ipv4Addr::new(b[0], b[1], b[2], b[3]))
}

fn extract_first_ipv6(dns: &[u8]) -> Option<std::net::Ipv6Addr> {
    extract_first_ip_by_type(dns, 28, 16).map(|b| {
        let mut arr = [0u8; 16];
        arr.copy_from_slice(b);
        std::net::Ipv6Addr::from(arr)
    })
}

fn extract_first_ip_by_type<'a>(dns: &'a [u8], want_type: u16, want_len: usize) -> Option<&'a [u8]> {
    if dns.len() < 12 {
        return None;
    }
    let qd = u16::from_be_bytes([dns[4], dns[5]]) as usize;
    let an = u16::from_be_bytes([dns[6], dns[7]]) as usize;
    let mut pos = 12usize;
    for _ in 0..qd {
        while pos < dns.len() && dns[pos] != 0 {
            if (dns[pos] & 0xC0) == 0xC0 {
                pos += 2;
                break;
            }
            pos += 1 + dns[pos] as usize;
        }
        if pos < dns.len() && dns[pos] == 0 {
            pos += 1;
        }
        pos += 4;
    }
    for _ in 0..an {
        if pos + 12 > dns.len() {
            return None;
        }
        if (dns[pos] & 0xC0) == 0xC0 {
            pos += 2;
        } else {
            while pos < dns.len() && dns[pos] != 0 {
                pos += 1 + dns[pos] as usize;
            }
            pos += 1;
        }
        if pos + 10 > dns.len() {
            return None;
        }
        let rtype = u16::from_be_bytes([dns[pos], dns[pos + 1]]);
        let rdlen = u16::from_be_bytes([dns[pos + 8], dns[pos + 9]]) as usize;
        pos += 10;
        if rtype == want_type && rdlen == want_len && pos + want_len <= dns.len() {
            return Some(&dns[pos..pos + want_len]);
        }
        pos += rdlen;
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bootstrap_ips_do_not_misroute_family_endpoints() {
        let f1 = resolve_endpoint("custom", "https://doh.familyshield.opendns.com/dns-query");
        assert_eq!(f1.bootstrap_ips[0].to_string(), "208.67.222.123");

        let f2 = resolve_endpoint("custom", "https://family.adguard-dns.com/dns-query");
        assert_eq!(f2.bootstrap_ips[0].to_string(), "94.140.14.15");

        let cb = resolve_endpoint("cleanbrowsing", "");
        assert!(!cb.allow_dot_853);
    }

    #[test]
    fn chunked_reader_consumes_trailing_crlf_cleanly() {
        let mut stream_data = Vec::new();
        let dns_payload = [0x11u8; 16];
        stream_data.extend_from_slice(b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n10\r\n");
        stream_data.extend_from_slice(&dns_payload);
        stream_data.extend_from_slice(b"\r\n0\r\n\r\nNEXT");
        let mut cursor = std::io::Cursor::new(stream_data);
        let (body, keep_alive) = read_http_dns_response(&mut cursor).unwrap();
        assert_eq!(body, dns_payload);
        assert!(keep_alive);
        let mut rem = String::new();
        cursor.read_to_string(&mut rem).unwrap();
        assert_eq!(rem, "NEXT"); // Exact byte boundary preserved!
    }

    #[test]
    fn custom_doh_rejects_invalid_and_preserves_query() {
        assert!(resolve_endpoint_checked("custom", "").is_err());
        assert!(resolve_endpoint_checked("custom", "http://1.1.1.1/dns-query").is_err());
        assert!(resolve_endpoint_checked("custom", "https://127.0.0.1/dns-query").is_err());
        assert!(resolve_endpoint_checked("custom", "https://192.168.1.1/dns-query").is_err());
        assert!(resolve_endpoint_checked("custom", "https://[::1]/dns-query").is_err());

        let ok = resolve_endpoint_checked("custom", "https://dns.example.org:8443/custom?profile=strict&v=2").unwrap();
        assert_eq!(ok.host, "dns.example.org");
        assert_eq!(ok.port, 8443);
        assert_eq!(ok.path, "/custom?profile=strict&v=2");
    }
}
