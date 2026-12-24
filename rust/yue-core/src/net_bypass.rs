//! Opens sites the network operator blocks, without a VPN.
//!
//! A tiny proxy on the loopback address serves only the hosts it was given. For those it
//!  - asks a DNS-over-HTTPS resolver for the real address, since operators answer with a fake one;
//!  - sends the TLS greeting in two pieces, cut inside the server name, since operators also read that name.
//!
//! It never decrypts anything: the page is still encrypted between the WebView and the site, and the
//! WebView still checks the certificate. Every other host is refused, so it is not an open relay.

use once_cell::sync::Lazy;
use rustls::pki_types::ServerName;
use rustls::ClientConnection;
use std::collections::{HashMap, HashSet};
use std::io::{Read, Write};
use std::net::{IpAddr, Ipv4Addr, Shutdown, SocketAddr, TcpListener, TcpStream, ToSocketAddrs};
use std::sync::atomic::{AtomicU16, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, RwLock};
use std::thread;
use std::time::{Duration, Instant};

use crate::dns_vpn::doh::{self, DohResolver, SHARED_TLS_CONFIG};

const MAX_CLIENTS: usize = 256;
const CONNECT_TIMEOUT: Duration = Duration::from_millis(4000);
const ANSWER_TIMEOUT: Duration = Duration::from_millis(4000);
const TOTAL_BUDGET: Duration = Duration::from_secs(20);

static PORT: AtomicU16 = AtomicU16::new(0);
static CLIENTS: AtomicUsize = AtomicUsize::new(0);
static HOSTS: Lazy<RwLock<HashSet<String>>> = Lazy::new(|| RwLock::new(HashSet::new()));
static RESOLVER: Lazy<RwLock<Option<Arc<DohResolver>>>> = Lazy::new(|| RwLock::new(None));
/// What worked last time for a host, so the next connection starts there.
static LAST_GOOD: Lazy<Mutex<HashMap<String, Split>>> = Lazy::new(|| Mutex::new(HashMap::new()));

/// How the TLS greeting is cut.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Split {
    /// Two TCP segments.
    Segments,
    /// Two TLS records, for operators that put TCP segments back together.
    Records,
}

// ---------------------------------------------------------------------------------------------
// Control

/// DNS resolver for blocked hosts: the one the user picked, else Google, with Cloudflare behind it.
pub fn configure(provider: &str, custom_url: &str) {
    let name = if provider.is_empty() || provider == "auto" { "google" } else { provider };
    let ep = doh::resolve_endpoint(name, custom_url);
    let fb = doh::fallback_for(&ep);
    if let Ok(mut r) = RESOLVER.write() {
        *r = Some(Arc::new(DohResolver::with_fallback(ep, Some(fb))));
    }
}

fn resolver() -> Arc<DohResolver> {
    if let Some(r) = RESOLVER.read().ok().and_then(|g| g.clone()) {
        return r;
    }
    configure("", "");
    RESOLVER.read().ok().and_then(|g| g.clone()).unwrap_or_else(|| Arc::new(DohResolver::new(doh::resolve_endpoint("google", ""))))
}

/// One host per line. A leading dot also covers every name below it.
pub fn set_hosts(lines: &str) {
    let set: HashSet<String> = lines
        .lines()
        .map(|l| l.trim().trim_end_matches('.').to_ascii_lowercase())
        .filter(|l| !l.is_empty())
        .take(2000)
        .collect();
    if let Ok(mut h) = HOSTS.write() {
        *h = set;
    }
}

fn is_listed(host: &str, hosts: &HashSet<String>) -> bool {
    if hosts.contains(host) || hosts.contains(&format!(".{host}")) {
        return true;
    }
    host.char_indices().any(|(i, c)| c == '.' && hosts.contains(&host[i..]))
}

/// Starts the proxy once and returns its port, or 0 when no port could be opened.
pub fn start() -> u16 {
    static GATE: Mutex<()> = Mutex::new(());
    let Ok(_g) = GATE.lock() else { return 0 };
    let cur = PORT.load(Ordering::Acquire);
    if cur != 0 {
        return cur;
    }
    let Ok(listener) = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)) else { return 0 };
    let Ok(port) = listener.local_addr().map(|a| a.port()) else { return 0 };
    let spawned = thread::Builder::new().name("yue-bypass".into()).stack_size(128 * 1024).spawn(move || {
        for conn in listener.incoming() {
            match conn {
                Ok(c) => accept(c),
                Err(_) => thread::sleep(Duration::from_millis(50)),
            }
        }
    });
    if spawned.is_err() {
        return 0;
    }
    PORT.store(port, Ordering::Release);
    port
}

struct Slot;
impl Drop for Slot {
    fn drop(&mut self) {
        CLIENTS.fetch_sub(1, Ordering::AcqRel);
    }
}

fn accept(client: TcpStream) {
    let slot = Slot;
    if CLIENTS.fetch_add(1, Ordering::AcqRel) >= MAX_CLIENTS {
        return;
    }
    let _ = thread::Builder::new().name("yue-bypass-c".into()).stack_size(256 * 1024).spawn(move || {
        let _slot = slot;
        let _ = serve(client);
    });
}

// ---------------------------------------------------------------------------------------------
// One client

fn serve(mut client: TcpStream) -> std::io::Result<()> {
    let _ = client.set_nodelay(true);
    client.set_read_timeout(Some(Duration::from_secs(20)))?;
    let Some((head, rest)) = read_head(&mut client)? else { return Ok(()) };
    let Some(req) = parse_request(&head) else { return refuse(&mut client, "400 Bad Request") };
    let listed = HOSTS.read().map(|h| is_listed(&req.host, &h)).unwrap_or(false);
    if !listed || (req.port != 443 && req.port != 80) {
        return refuse(&mut client, "403 Forbidden");
    }
    let ips = resolve(&req.host);
    if ips.is_empty() {
        return refuse(&mut client, "502 Bad Gateway");
    }
    if req.connect {
        client.write_all(b"HTTP/1.1 200 OK\r\n\r\n")?;
        let hello = read_greeting(&mut client, rest)?;
        if hello.is_empty() {
            return Ok(());
        }
        if let Some((server, first)) = greet(&req.host, &ips, req.port, &hello) {
            client.write_all(&first)?;
            relay(client, server);
        }
        // Nothing to say otherwise: the tunnel is open, so closing it is the error.
        return Ok(());
    }
    // Plain http:// page: cut inside the Host header, which operators read the same way.
    let cut = find(&req.forward, req.host.as_bytes()).map(|p| p + req.host.len() / 2).unwrap_or(1);
    for ip in &ips {
        let Ok(mut server) = TcpStream::connect_timeout(&SocketAddr::new(*ip, req.port), CONNECT_TIMEOUT) else { continue };
        let _ = server.set_nodelay(true);
        server.write_all(&req.forward[..cut])?;
        pause();
        server.write_all(&req.forward[cut..])?;
        server.write_all(&rest)?;
        relay(client, server);
        return Ok(());
    }
    refuse(&mut client, "502 Bad Gateway")
}

fn refuse(client: &mut TcpStream, status: &str) -> std::io::Result<()> {
    client.write_all(format!("HTTP/1.1 {status}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").as_bytes())
}

/// Gives the first piece time to leave on its own.
fn pause() {
    thread::sleep(Duration::from_millis(4));
}

fn find(hay: &[u8], needle: &[u8]) -> Option<usize> {
    if needle.is_empty() || hay.len() < needle.len() {
        return None;
    }
    hay.windows(needle.len()).position(|w| w.eq_ignore_ascii_case(needle))
}

fn read_head(s: &mut TcpStream) -> std::io::Result<Option<(Vec<u8>, Vec<u8>)>> {
    let mut buf = Vec::with_capacity(1024);
    let mut chunk = [0u8; 4096];
    loop {
        if let Some(p) = buf.windows(4).position(|w| w == b"\r\n\r\n") {
            let rest = buf.split_off(p + 4);
            return Ok(Some((buf, rest)));
        }
        if buf.len() > 64 * 1024 {
            return Ok(None);
        }
        let n = s.read(&mut chunk)?;
        if n == 0 {
            return Ok(None);
        }
        buf.extend_from_slice(&chunk[..n]);
    }
}

#[derive(Debug, PartialEq, Eq)]
struct ProxyRequest {
    connect: bool,
    host: String,
    port: u16,
    /// For plain HTTP: the request as the site expects it.
    forward: Vec<u8>,
}

fn split_authority(a: &str, default_port: u16) -> Option<(String, u16)> {
    let a = a.rsplit('@').next()?;
    let (h, p) = match a.rsplit_once(':') {
        Some((h, p)) if !h.contains(':') => (h, p.parse().ok()?),
        _ => (a, default_port),
    };
    let h = h.trim_end_matches('.').to_ascii_lowercase();
    if h.is_empty() || h.starts_with('[') || h.parse::<IpAddr>().is_ok() {
        return None;
    }
    Some((h, p))
}

fn parse_request(head: &[u8]) -> Option<ProxyRequest> {
    let text = std::str::from_utf8(head).ok()?;
    let mut lines = text.split("\r\n");
    let mut first = lines.next()?.split(' ');
    let (method, target, version) = (first.next()?, first.next()?, first.next()?);
    if method == "CONNECT" {
        let (host, port) = split_authority(target, 443)?;
        return Some(ProxyRequest { connect: true, host, port, forward: Vec::new() });
    }
    let rest = target.strip_prefix("http://")?;
    let (auth, path) = match rest.find(['/', '?']) {
        Some(i) => (&rest[..i], &rest[i..]),
        None => (rest, "/"),
    };
    let (host, port) = split_authority(auth, 80)?;
    let slash = if path.starts_with('/') { "" } else { "/" };
    let mut out = format!("{method} {slash}{path} {version}\r\n");
    for l in lines.filter(|l| !l.is_empty()) {
        let name = l.split(':').next().unwrap_or("").to_ascii_lowercase();
        if name == "proxy-connection" || name == "connection" || name == "proxy-authorization" {
            // One request per connection; a WebSocket upgrade must keep its own header.
            if name == "connection" && l.to_ascii_lowercase().contains("upgrade") {
                out.push_str(l);
                out.push_str("\r\n");
            }
            continue;
        }
        out.push_str(l);
        out.push_str("\r\n");
    }
    if !out.to_ascii_lowercase().contains("\r\nconnection:") {
        out.push_str("Connection: close\r\n");
    }
    out.push_str("\r\n");
    Some(ProxyRequest { connect: false, host, port, forward: out.into_bytes() })
}

// ---------------------------------------------------------------------------------------------
// Addresses

pub fn is_public(ip: &IpAddr) -> bool {
    match ip {
        IpAddr::V4(v) => {
            let o = v.octets();
            !(v.is_loopback() || v.is_private() || v.is_link_local() || v.is_unspecified() || v.is_broadcast()
                || v.is_multicast() || v.is_documentation() || o[0] == 0 || (o[0] == 100 && (o[1] & 0xC0) == 64))
        }
        IpAddr::V6(v) => {
            if let Some(m) = v.to_ipv4_mapped() {
                return is_public(&IpAddr::V4(m));
            }
            let s = v.segments();
            !(v.is_loopback() || v.is_unspecified() || v.is_multicast() || (s[0] & 0xFE00) == 0xFC00 || (s[0] & 0xFFC0) == 0xFE80)
        }
    }
}

fn doh_lookup(host: &str) -> Vec<IpAddr> {
    let r = resolver();
    let mut out: Vec<IpAddr> = Vec::new();
    if let Some(resp) = r.resolve(&doh::build_dns_query(host, 1), &|_| true) {
        out.extend(doh::extract_ips(&resp).into_iter().filter(is_public).take(3));
    }
    if out.is_empty() {
        if let Some(resp) = r.resolve(&doh::build_dns_query(host, 28), &|_| true) {
            out.extend(doh::extract_ips(&resp).into_iter().filter(is_public).take(3));
        }
    }
    out
}

fn system_lookup(host: &str) -> Vec<IpAddr> {
    (host, 443u16).to_socket_addrs().map(|it| it.map(|a| a.ip()).collect()).unwrap_or_default()
}

/// Real addresses. The system resolver is the last resort: with Yue's Secure DNS on it is right too.
fn resolve(host: &str) -> Vec<IpAddr> {
    let found = doh_lookup(host);
    if !found.is_empty() {
        return found;
    }
    system_lookup(host).into_iter().filter(is_public).take(3).collect()
}

// ---------------------------------------------------------------------------------------------
// TLS greeting

/// Where the server name sits in a ClientHello record: (start, length).
pub fn sni_span(b: &[u8]) -> Option<(usize, usize)> {
    let u16at = |p: usize| -> Option<usize> { Some(((*b.get(p)? as usize) << 8) | *b.get(p + 1)? as usize) };
    if *b.first()? != 0x16 || *b.get(5)? != 0x01 {
        return None;
    }
    let mut p = 5 + 4 + 2 + 32;
    p += 1 + *b.get(p)? as usize; // session id
    p += 2 + u16at(p)?; // cipher suites
    p += 1 + *b.get(p)? as usize; // compression
    let end = p + 2 + u16at(p)?;
    p += 2;
    while p + 4 <= end {
        let (kind, len) = (u16at(p)?, u16at(p + 2)?);
        if kind == 0 {
            // list length (2), type (1), name length (2), name
            let n = u16at(p + 7)?;
            let start = p + 9;
            return if *b.get(p + 6)? == 0 && n > 0 && start + n <= b.len() { Some((start, n)) } else { None };
        }
        p += 4 + len;
    }
    None
}

/// The same greeting as two TLS records cut at [at].
fn as_two_records(hello: &[u8], at: usize) -> Option<(Vec<u8>, Vec<u8>)> {
    let len = ((*hello.get(3)? as usize) << 8) | *hello.get(4)? as usize;
    let end = 5 + len;
    if at <= 5 || at >= end || end > hello.len() {
        return None;
    }
    let record = |part: &[u8]| {
        let mut r = vec![hello[0], hello[1], hello[2], (part.len() >> 8) as u8, part.len() as u8];
        r.extend_from_slice(part);
        r
    };
    let mut second = record(&hello[at..end]);
    second.extend_from_slice(&hello[end..]);
    Some((record(&hello[5..at]), second))
}

/// Reads until the whole first TLS record is here (other protocols: whatever came first).
fn read_greeting(s: &mut TcpStream, mut buf: Vec<u8>) -> std::io::Result<Vec<u8>> {
    let mut chunk = [0u8; 8192];
    loop {
        if !buf.is_empty() && buf[0] != 0x16 {
            return Ok(buf);
        }
        if buf.len() >= 5 && buf.len() >= 5 + (((buf[3] as usize) << 8) | buf[4] as usize) {
            return Ok(buf);
        }
        let n = s.read(&mut chunk)?;
        if n == 0 {
            return Ok(Vec::new());
        }
        buf.extend_from_slice(&chunk[..n]);
    }
}

fn send_greeting(s: &mut TcpStream, hello: &[u8], how: Split) -> std::io::Result<()> {
    let Some((start, len)) = sni_span(hello) else { return s.write_all(hello) };
    let at = start + len / 2;
    let (a, b) = match how {
        Split::Records => as_two_records(hello, at).unwrap_or_else(|| (hello[..at].to_vec(), hello[at..].to_vec())),
        Split::Segments => (hello[..at].to_vec(), hello[at..].to_vec()),
    };
    s.write_all(&a)?;
    pause();
    s.write_all(&b)
}

fn split_order(host: &str) -> [Split; 2] {
    // Prefer two TLS records by default: TCP-reassembling ISP DPI drops Split::Segments
    // silently until timeout, whereas servers rejecting two records reply with alert 0x15 quickly.
    let known = LAST_GOOD.lock().ok().and_then(|m| m.get(host).copied());
    if known == Some(Split::Segments) {
        [Split::Segments, Split::Records]
    } else {
        [Split::Records, Split::Segments]
    }
}

fn remember_good(host: &str, how: Split) {
    if let Ok(mut m) = LAST_GOOD.lock() {
        if m.len() > 512 {
            m.clear();
        }
        m.insert(host.to_string(), how);
    }
}

/// Connects and greets, trying each address and each way to cut until the site answers.
/// Safe to repeat: nothing but the greeting has been sent before the first answer.
fn greet(host: &str, ips: &[IpAddr], port: u16, hello: &[u8]) -> Option<(TcpStream, Vec<u8>)> {
    let t0 = Instant::now();
    let order = split_order(host);
    for ip in ips {
        for how in order {
            if t0.elapsed() > TOTAL_BUDGET {
                return None;
            }
            let Ok(mut s) = TcpStream::connect_timeout(&SocketAddr::new(*ip, port), CONNECT_TIMEOUT) else {
                // This IP itself is unreachable; skip trying the second split mode on it.
                break;
            };
            let _ = s.set_nodelay(true);
            let _ = s.set_read_timeout(Some(ANSWER_TIMEOUT));
            if send_greeting(&mut s, hello, how).is_err() {
                continue;
            }
            let mut first = vec![0u8; 16 * 1024];
            match s.read(&mut first) {
                Ok(n) if n > 0 => {
                    // A bare alert (0x15) to the two-record form means the site cannot read it.
                    if first[0] == 0x15 && how == Split::Records {
                        continue;
                    }
                    first.truncate(n);
                    remember_good(host, how);
                    return Some((s, first));
                }
                _ => continue,
            }
        }
    }
    None
}

fn relay(client: TcpStream, server: TcpStream) {
    let _ = client.set_read_timeout(None);
    let _ = server.set_read_timeout(None);
    let (Ok(mut c_in), Ok(mut s_out)) = (client.try_clone(), server.try_clone()) else { return };
    let up = thread::Builder::new().name("yue-bypass-u".into()).stack_size(128 * 1024).spawn(move || {
        pump(&mut c_in, &mut s_out);
        let _ = s_out.shutdown(Shutdown::Write);
    });
    let (mut s_in, mut c_out) = (server, client);
    pump(&mut s_in, &mut c_out);
    // The site is done: release the other direction too, or it would wait for the browser forever.
    let _ = c_out.shutdown(Shutdown::Both);
    let _ = s_in.shutdown(Shutdown::Both);
    if let Ok(h) = up {
        let _ = h.join();
    }
}

fn pump(from: &mut TcpStream, to: &mut TcpStream) {
    let mut buf = vec![0u8; 32 * 1024];
    loop {
        match from.read(&mut buf) {
            Ok(0) => return,
            Ok(n) => {
                if to.write_all(&buf[..n]).is_err() {
                    return;
                }
            }
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => {}
            Err(_) => return,
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Diagnosis

#[derive(Debug, PartialEq, Eq)]
enum Reply {
    /// A valid certificate for the host: the real site answered.
    Valid,
    /// Someone answered with a certificate that is not valid for the host.
    BadCertificate,
    None,
}

const WRONG_DNS_TIMEOUT: Duration = Duration::from_millis(1800);

fn handshake(host: &str, ip: IpAddr, how: Option<Split>) -> bool {
    shake(host, ip, how) == Reply::Valid
}

fn shake(host: &str, ip: IpAddr, how: Option<Split>) -> Reply {
    shake_with_timeout(host, ip, how, ANSWER_TIMEOUT)
}

fn shake_with_timeout(host: &str, ip: IpAddr, how: Option<Split>, read_timeout: Duration) -> Reply {
    let Ok(name) = ServerName::try_from(host.to_string()) else { return Reply::None };
    let Ok(mut conn) = ClientConnection::new(SHARED_TLS_CONFIG.clone(), name) else { return Reply::None };
    let Ok(mut s) = TcpStream::connect_timeout(&SocketAddr::new(ip, 443), CONNECT_TIMEOUT.min(read_timeout)) else { return Reply::None };
    let _ = s.set_nodelay(true);
    let _ = s.set_read_timeout(Some(read_timeout));
    let _ = s.set_write_timeout(Some(CONNECT_TIMEOUT.min(read_timeout)));
    let mut hello = Vec::new();
    while conn.wants_write() {
        if conn.write_tls(&mut hello).is_err() {
            return Reply::None;
        }
    }
    let sent = match how {
        Some(h) => send_greeting(&mut s, &hello, h),
        None => s.write_all(&hello),
    };
    if sent.is_err() {
        return Reply::None;
    }
    while conn.is_handshaking() {
        if let Err(e) = conn.complete_io(&mut s) {
            let bad = e.get_ref().and_then(|x| x.downcast_ref::<rustls::Error>());
            return if matches!(bad, Some(rustls::Error::InvalidCertificate(_))) { Reply::BadCertificate } else { Reply::None };
        }
    }
    Reply::Valid
}

/// Why a site did not open. Returns
///  - `DNS`: the operator hands out a wrong address, the real one works;
///  - `NAME`: the operator cuts connections that carry the site's name, splitting it works;
///  - `OK`: the normal way works, nothing to do;
///  - `DOWN`: the site cannot be reached either way, so it is not (only) a block.
pub fn diagnose(host: &str) -> &'static str {
    let host = host.trim().trim_end_matches('.').to_ascii_lowercase();
    if host.is_empty() || !host.contains('.') || host.parse::<IpAddr>().is_ok() {
        return "DOWN";
    }
    let h2 = host.clone();
    let sys = thread::spawn(move || system_lookup(&h2));
    let real = doh_lookup(&host);
    if real.is_empty() {
        return "DOWN";
    }
    let sys = sys.join().unwrap_or_default();
    let sys_ok = sys.iter().find(|ip| is_public(ip)).copied();
    if let Some(ip) = sys_ok {
        match shake(&host, ip, None) {
            Reply::Valid => return "OK",
            // The right address with a bad certificate is the site's own fault.
            Reply::BadCertificate if real.contains(&ip) => return "DOWN",
            _ => {}
        }
    }
    let order = split_order(&host);
    for ip in real.iter().take(2).copied() {
        for how in order {
            if handshake(&host, ip, Some(how)) {
                remember_good(&host, how);
                let wrong_dns = sys_ok.map_or(true, |s| !real.contains(&s))
                    && shake_with_timeout(&host, ip, None, WRONG_DNS_TIMEOUT) == Reply::Valid;
                return if wrong_dns { "DNS" } else { "NAME" };
            }
        }
    }
    "DOWN"
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hello_for(host: &str) -> Vec<u8> {
        let name = ServerName::try_from(host.to_string()).unwrap();
        let mut c = ClientConnection::new(SHARED_TLS_CONFIG.clone(), name).unwrap();
        let mut out = Vec::new();
        c.write_tls(&mut out).unwrap();
        out
    }

    #[test]
    fn finds_the_name_in_a_real_greeting() {
        let h = hello_for("www.example.com");
        let (p, n) = sni_span(&h).unwrap();
        assert_eq!(&h[p..p + n], b"www.example.com");
        assert!(sni_span(&h[..p + 3]).is_none());
        assert!(sni_span(b"GET / HTTP/1.1\r\n").is_none());
        assert!(sni_span(&[]).is_none());
    }

    #[test]
    fn neither_piece_carries_the_name_and_nothing_is_lost() {
        let h = hello_for("www.example.com");
        let (p, n) = sni_span(&h).unwrap();
        let (a, b) = as_two_records(&h, p + n / 2).unwrap();
        for part in [&a, &b] {
            assert!(find(part, b"www.example.com").is_none());
            assert_eq!(part.len(), 5 + (((part[3] as usize) << 8) | part[4] as usize));
        }
        assert_eq!([&a[5..], &b[5..]].concat(), h[5..]);
    }

    #[test]
    fn only_listed_hosts_are_served() {
        let set: HashSet<String> = [".medium.com", "cdn.example.net"].iter().map(|s| s.to_string()).collect();
        assert!(is_listed("medium.com", &set));
        assert!(is_listed("a.b.medium.com", &set));
        assert!(is_listed("cdn.example.net", &set));
        assert!(!is_listed("x.cdn.example.net", &set));
        assert!(!is_listed("notmedium.com", &set));
        assert!(!is_listed("example.net", &set));
    }

    #[test]
    fn parses_both_request_forms() {
        let c = parse_request(b"CONNECT Medium.com:443 HTTP/1.1\r\nHost: medium.com:443\r\n\r\n").unwrap();
        assert!(c.connect && c.host == "medium.com" && c.port == 443);
        let g = parse_request(b"GET http://a.com?x=1 HTTP/1.1\r\nHost: a.com\r\nProxy-Connection: keep-alive\r\nCookie: k=v\r\n\r\n").unwrap();
        let t = String::from_utf8(g.forward).unwrap();
        assert!(t.starts_with("GET /?x=1 HTTP/1.1\r\nHost: a.com\r\nCookie: k=v\r\n"));
        assert!(t.ends_with("Connection: close\r\n\r\n") && !t.contains("Proxy-"));
        assert!(parse_request(b"CONNECT 127.0.0.1:443 HTTP/1.1\r\n\r\n").is_none());
        assert!(parse_request(b"CONNECT [::1]:443 HTTP/1.1\r\n\r\n").is_none());
        assert!(parse_request(b"GET / HTTP/1.1\r\n\r\n").is_none());
    }

    #[test]
    fn fake_answers_are_not_public() {
        for ip in ["127.0.0.1", "0.0.0.0", "10.1.2.3", "192.168.1.1", "100.64.0.1", "::1", "fe80::1", "fd00::1", "::ffff:127.0.0.1"] {
            assert!(!is_public(&ip.parse().unwrap()), "{ip}");
        }
        for ip in ["1.1.1.1", "162.159.152.4", "2606:4700::1111"] {
            assert!(is_public(&ip.parse().unwrap()), "{ip}");
        }
    }

    #[test]
    fn refuses_hosts_it_was_not_given() {
        let port = start();
        assert!(port != 0 && port == start());
        let mut s = TcpStream::connect(("127.0.0.1", port)).unwrap();
        s.write_all(b"CONNECT not-listed.example:443 HTTP/1.1\r\n\r\n").unwrap();
        let mut out = String::new();
        s.read_to_string(&mut out).unwrap();
        assert!(out.starts_with("HTTP/1.1 403"), "{out}");
    }

    #[test]
    fn prefers_records_split_unless_host_needs_segments() {
        let h_default = "fresh-records-default.example";
        assert_eq!(split_order(h_default), [Split::Records, Split::Segments]);

        let h_seg = "legacy-segments-only.example";
        remember_good(h_seg, Split::Segments);
        assert_eq!(split_order(h_seg), [Split::Segments, Split::Records]);

        remember_good(h_seg, Split::Records);
        assert_eq!(split_order(h_seg), [Split::Records, Split::Segments]);
    }

    /// Needs a network that blocks by name server: `cargo test net_bypass -- --ignored --nocapture`.
    #[test]
    #[ignore]
    fn live_diagnosis() {
        for h in ["rou.video", "medium.com", "www.bbc.com", "example.com", "expired.badssl.com", "khong-co-trang-nay-yue.com"] {
            let t = Instant::now();
            println!("{h}: {} in {:?}", diagnose(h), t.elapsed());
        }
        set_hosts(".medium.com\n.bbc.com");
        println!("proxy on {}", start());
        if let Ok(s) = std::env::var("YUE_HOLD") {
            thread::sleep(Duration::from_secs(s.parse().unwrap()));
        }
    }
}
