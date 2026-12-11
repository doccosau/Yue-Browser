use psl::Psl;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};
use url::{Host, Url};

pub const DEFAULT_SEARCH_TEMPLATE: &str = "https://www.google.com/search?q=%s";

const TRACKING_PARAMS: &[&str] = &[
    "utm_source",
    "utm_medium",
    "utm_campaign",
    "utm_term",
    "utm_content",
    "utm_id",
    "utm_cid",
    "utm_reader",
    "utm_name",
    "utm_social",
    "utm_social-type",
    "fbclid",
    "gclid",
    "dclid",
    "gbraid",
    "wbraid",
    "msclkid",
    "yclid",
    "mc_cid",
    "mc_eid",
    "igshid",
    "si",
    "ref_src",
    "ref_url",
    "oly_anon_id",
    "oly_enc_id",
    "rb_clickid",
    "s_kwcid",
    "_hsenc",
    "_hsmi",
    "mkt_tok",
    "tt_medium",
    "tt_content",
    "spm",
    "zanpid",
];

/// Strip ASCII control characters (tabs, CR, LF) that WHATWG URL removes.
fn strip_ascii_controls(input: &str) -> String {
    input
        .chars()
        .filter(|&c| c != '\t' && c != '\r' && c != '\n')
        .collect()
}

/// Extract host strictly via WHATWG URL parsing.
/// Immune to backslash confusion (`https://attacker.com\@trusted.com` -> `attacker.com`)
/// and `userinfo@host` spoofing.
pub fn extract_host(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let parsed = match Url::parse(trimmed) {
        Ok(u) => u,
        Err(_) => {
            if trimmed.contains("://") {
                return String::new();
            }
            match Url::parse(&format!("https://{trimmed}")) {
                Ok(u) => u,
                Err(_) => return String::new(),
            }
        }
    };
    match parsed.scheme() {
        "http" | "https" | "ws" | "wss" => match parsed.host() {
            Some(Host::Domain(d)) => d.to_ascii_lowercase(),
            Some(Host::Ipv4(ip)) => ip.to_string(),
            Some(Host::Ipv6(ip)) => format!("[{ip}]"),
            None => String::new(),
        },
        _ => String::new(),
    }
}

/// Extract normalized origin (`scheme://host[:non-default-port]`) strictly via WHATWG URL.
pub fn extract_origin(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let Ok(parsed) = Url::parse(trimmed) else {
        return String::new();
    };
    match parsed.scheme() {
        "http" | "https" => {
            let host = match parsed.host() {
                Some(Host::Domain(d)) => d.to_ascii_lowercase(),
                Some(Host::Ipv4(ip)) => ip.to_string(),
                Some(Host::Ipv6(ip)) => format!("[{ip}]"),
                None => return String::new(),
            };
            match parsed.port() {
                Some(p) => format!("{}://{}:{}", parsed.scheme(), host, p),
                None => format!("{}://{}", parsed.scheme(), host),
            }
        }
        _ => String::new(),
    }
}

/// Extract registrable eTLD+1 domain using Mozilla's Public Suffix List.
/// Returns empty string for IPs, invalid hosts, or bare public suffixes (`co.uk`, `github.io`).
pub fn extract_registrable_domain(raw: &str) -> String {
    let host = extract_host(raw);
    if host.is_empty() || host.starts_with('[') || host.parse::<IpAddr>().is_ok() {
        return String::new();
    }
    let trimmed = host.trim_end_matches('.');
    if trimmed.is_empty() {
        return String::new();
    }
    psl::List
        .domain(trimmed.as_bytes())
        .and_then(|d| std::str::from_utf8(d.as_bytes()).ok())
        .map(|s| s.to_ascii_lowercase())
        .unwrap_or_default()
}

fn is_private_or_loopback_v4(ip: Ipv4Addr) -> bool {
    let [a, b, _, _] = ip.octets();
    a == 127
        || a == 10
        || a == 0
        || (a == 172 && (16..=31).contains(&b))
        || (a == 192 && b == 168)
        || (a == 169 && b == 254)
        || (a == 100 && (64..=127).contains(&b)) // CGNAT
}

fn is_private_or_loopback_v6(ip: Ipv6Addr) -> bool {
    if ip.is_loopback() || ip.is_unspecified() {
        return true;
    }
    if let Some(v4) = ip.to_ipv4_mapped() {
        return is_private_or_loopback_v4(v4);
    }
    let seg0 = ip.segments()[0];
    // Unique local fc00::/7 or link-local fe80::/10
    (seg0 & 0xfe00) == 0xfc00 || (seg0 & 0xffc0) == 0xfe80
}

pub fn is_private_or_loopback_ip(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => is_private_or_loopback_v4(v4),
        IpAddr::V6(v6) => is_private_or_loopback_v6(v6),
    }
}

/// Returns true iff the parsed host is localhost, .local/.lan, or a loopback/private/link-local IP.
/// Immune to prefix spoofing like `http://127.0.0.1.attacker.com/` or `http://localhost:80@attacker.com/`.
pub fn is_loopback_or_private(raw: &str) -> bool {
    let trimmed = raw.trim();
    let parsed = match Url::parse(trimmed) {
        Ok(u) => u,
        Err(_) => match Url::parse(&format!("http://{trimmed}")) {
            Ok(u) => u,
            Err(_) => return false,
        },
    };
    match parsed.host() {
        Some(Host::Ipv4(v4)) => is_private_or_loopback_v4(v4),
        Some(Host::Ipv6(v6)) => is_private_or_loopback_v6(v6),
        Some(Host::Domain(d)) => {
            let lower = d.to_ascii_lowercase();
            lower == "localhost"
                || lower.ends_with(".localhost")
                || lower.ends_with(".local")
                || lower.ends_with(".lan")
        }
        None => false,
    }
}

/// Upgrade external `http://` URLs to `https://` while keeping loopback/private LAN hosts on `http://`.
pub fn upgrade_external_http_to_https(raw: &str) -> String {
    let Ok(mut parsed) = Url::parse(raw.trim()) else {
        return raw.trim().to_string();
    };
    if parsed.scheme() == "http" && !is_loopback_or_private(parsed.as_str()) {
        let _ = parsed.set_scheme("https");
    }
    parsed.into()
}

fn looks_like_navigable_host_or_path(input: &str) -> bool {
    if input.is_empty() || input.chars().any(char::is_whitespace) {
        return false;
    }
    let candidate = format!("https://{input}");
    let Ok(parsed) = Url::parse(&candidate) else {
        return false;
    };
    let Some(host) = parsed.host() else {
        return false;
    };
    match host {
        Host::Ipv4(_) | Host::Ipv6(_) => {
            // Ensure user didn't type a bare decimal like "3.14" (which WHATWG parses as 3.0.0.14!).
            let authority_end = input.find(['/', '?', '#']).unwrap_or(input.len());
            let authority = &input[..authority_end];
            let host_part = if authority.starts_with('[') {
                authority
            } else {
                authority.split(':').next().unwrap_or(authority)
            };
            if host_part.starts_with('[') {
                true
            } else {
                // Require strict dotted-quad IPv4 (4 numeric octets 0..=255)
                let parts: Vec<&str> = host_part.split('.').collect();
                parts.len() == 4
                    && parts
                        .iter()
                        .all(|p| !p.is_empty() && p.chars().all(|c| c.is_ascii_digit()) && p.parse::<u8>().is_ok())
            }
        }
        Host::Domain(d) => {
            let lower = d.to_ascii_lowercase();
            if lower == "localhost" {
                return true;
            }
            let Some((_, tld)) = lower.rsplit_once('.') else {
                return false;
            };
            // Reject numeric/version pseudo-TLDs like "3.14", "2.50", "v1.20"
            if tld.len() < 2 || tld.len() > 24 {
                return false;
            }
            let valid_tld = tld.starts_with("xn--")
                || tld.chars().all(|c| c.is_ascii_alphabetic());
            valid_tld && !lower.starts_with('.') && !lower.ends_with('.')
        }
    }
}

pub fn build_search_url(query: &str, search_template: &str) -> String {
    let tpl = if search_template.contains("%s") {
        search_template
    } else {
        DEFAULT_SEARCH_TEMPLATE
    };
    let mut encoded = String::with_capacity(query.len() * 2);
    for b in query.as_bytes() {
        match *b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                encoded.push(*b as char);
            }
            b' ' => encoded.push('+'),
            other => {
                encoded.push('%');
                encoded.push_str(&format!("{other:02X}"));
            }
        }
    }
    tpl.replace("%s", &encoded)
}

/// Classify raw omnibox input into a normalized navigable URL (HTTPS-first for external hosts,
/// HTTP for loopback/LAN, lowercase `yue://` for internal pages, or search URL).
pub fn classify_input(raw: &str, search_template: &str) -> String {
    let cleaned = strip_ascii_controls(raw);
    let trimmed = cleaned.trim();
    if trimmed.is_empty() {
        return "yue://newtab".to_string();
    }

    let lower = trimmed.to_ascii_lowercase();
    if lower.starts_with("yue://") {
        return lower;
    }
    if lower == "about:blank" {
        return "about:blank".to_string();
    }

    if lower.starts_with("http://") || lower.starts_with("https://") {
        if let Ok(parsed) = Url::parse(trimmed) {
            return upgrade_external_http_to_https(parsed.as_str());
        }
        return build_search_url(trimmed, search_template);
    }

    // Never execute typed javascript:/file:/data: directly from omnibox; treat as search.
    if lower.starts_with("javascript:") || lower.starts_with("file:") || lower.starts_with("data:") {
        return build_search_url(trimmed, search_template);
    }

    if looks_like_navigable_host_or_path(trimmed) {
        let scheme = if is_loopback_or_private(trimmed) {
            "http"
        } else {
            "https"
        };
        if let Ok(parsed) = Url::parse(&format!("{scheme}://{trimmed}")) {
            return parsed.into();
        }
    }

    build_search_url(trimmed, search_template)
}

/// Strip known marketing/tracking query parameters without mangling unrelated query params.
pub fn strip_tracking_params(raw: &str) -> String {
    let Ok(mut parsed) = Url::parse(raw.trim()) else {
        return raw.to_string();
    };
    if parsed.query().is_none() {
        return parsed.into();
    }
    let mut kept: Vec<(String, String)> = Vec::new();
    let mut changed = false;
    for (k, v) in parsed.query_pairs() {
        let kl = k.to_ascii_lowercase();
        if TRACKING_PARAMS.iter().any(|&t| t == kl) {
            changed = true;
        } else {
            kept.push((k.into_owned(), v.into_owned()));
        }
    }
    if !changed {
        return parsed.into();
    }
    if kept.is_empty() {
        parsed.set_query(None);
    } else {
        let mut ser = parsed.query_pairs_mut();
        ser.clear();
        for (k, v) in kept {
            ser.append_pair(&k, &v);
        }
    }
    parsed.into()
}

fn percent_decode_strict(s: &str) -> String {
    let bytes = s.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(hi), Some(lo)) = (hex_val(bytes[i + 1]), hex_val(bytes[i + 2])) {
                out.push((hi << 4) | lo);
                i += 3;
                continue;
            }
        }
        // Preserve '+' literally (unlike application/x-www-form-urlencoded URLDecoder!)
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn hex_val(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

/// Safely extract `S.browser_fallback_url` strictly from the `#Intent;...;end` block.
/// Only allows valid `http://` or `https://` fallback URLs; preserves literal `+` chars.
pub fn extract_intent_fallback_url(intent_uri: &str) -> String {
    let Some(frag_idx) = intent_uri.find("#Intent;") else {
        return String::new();
    };
    let intent_block = &intent_uri[frag_idx + "#Intent;".len()..];
    let block_end = intent_block.find(";end").unwrap_or(intent_block.len());
    for part in intent_block[..block_end].split(';') {
        if let Some(raw_val) = part.strip_prefix("S.browser_fallback_url=") {
            let decoded = percent_decode_strict(raw_val);
            if let Ok(parsed) = Url::parse(decoded.trim()) {
                if matches!(parsed.scheme(), "http" | "https") {
                    return parsed.into();
                }
            }
        }
    }
    String::new()
}

/// Classify scanned QR payload safely: returns `"URL\n<normalized>"` only for valid http(s) URLs,
/// otherwise `"TEXT\n<raw>"` (neutralizing `javascript:`, `file:`, `intent:`, `data:` QR attacks).
pub fn sanitize_qr_payload(raw: &str) -> String {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return "TEXT\n".to_string();
    }
    if let Ok(parsed) = Url::parse(trimmed) {
        if matches!(parsed.scheme(), "http" | "https") && parsed.host().is_some() {
            let upgraded = upgrade_external_http_to_https(parsed.as_str());
            return format!("URL\n{upgraded}");
        }
    }
    format!("TEXT\n{trimmed}")
}

/// Format clean display host for the Omnibox pill (strips leading `www.`).
pub fn format_display_host(raw: &str) -> String {
    let host = extract_host(raw);
    if let Some(stripped) = host.strip_prefix("www.") {
        if !stripped.is_empty() {
            return stripped.to_string();
        }
    }
    host
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn blocks_backslash_authority_spoofing() {
        assert_eq!(
            extract_host("https://attacker.com\\@trusted.com"),
            "attacker.com"
        );
        assert_eq!(
            extract_origin("https://attacker.com\\@trusted.com/login"),
            "https://attacker.com"
        );
        assert_eq!(
            format_display_host("https://evil.org\\@accounts.google.com"),
            "evil.org"
        );
    }

    #[test]
    fn blocks_userinfo_and_prefix_loopback_bypass() {
        assert!(!is_loopback_or_private("http://127.0.0.1.attacker.com/"));
        assert!(!is_loopback_or_private("http://127.0.0.1@attacker.com/"));
        assert!(!is_loopback_or_private("http://localhost:80@attacker.com/"));
        assert!(!is_loopback_or_private("http://10.0.0.1@attacker.com/"));

        assert!(is_loopback_or_private("http://127.0.0.1:8080/test"));
        assert!(is_loopback_or_private("http://localhost/admin"));
        assert!(is_loopback_or_private("http://[::1]:3000/"));
        assert!(is_loopback_or_private("http://192.168.1.1/"));
        assert!(is_loopback_or_private("http://router.lan/"));
        assert!(is_loopback_or_private("http://nas.local:5000/"));
    }

    #[test]
    fn decimal_numbers_classify_as_search_not_url() {
        let r1 = classify_input("3.14", DEFAULT_SEARCH_TEMPLATE);
        assert!(r1.starts_with("https://www.google.com/search?q=3.14"));
        let r2 = classify_input("2.50", DEFAULT_SEARCH_TEMPLATE);
        assert!(r2.starts_with("https://www.google.com/search?q=2.50"));
        let r3 = classify_input("v1.20", DEFAULT_SEARCH_TEMPLATE);
        assert!(r3.starts_with("https://www.google.com/search?q=v1.20"));
    }

    #[test]
    fn valid_domains_ipv4_ipv6_and_internal_pages() {
        assert_eq!(
            classify_input("vnexpress.net", DEFAULT_SEARCH_TEMPLATE),
            "https://vnexpress.net/"
        );
        assert_eq!(
            classify_input("192.168.1.1", DEFAULT_SEARCH_TEMPLATE),
            "http://192.168.1.1/"
        );
        assert_eq!(
            classify_input("[::1]:8080/ping", DEFAULT_SEARCH_TEMPLATE),
            "http://[::1]:8080/ping"
        );
        assert_eq!(
            classify_input("YUE://NEWTAB", DEFAULT_SEARCH_TEMPLATE),
            "yue://newtab"
        );
        assert!(classify_input("javascript:alert(1)", DEFAULT_SEARCH_TEMPLATE)
            .starts_with("https://www.google.com/search?q="));
    }

    #[test]
    fn strips_tracking_params_cleanly() {
        let cleaned = strip_tracking_params(
            "https://example.com/news?id=42&utm_source=fb&fbclid=abc&oly_anon_id=1#top",
        );
        assert_eq!(cleaned, "https://example.com/news?id=42#top");
    }

    #[test]
    fn extracts_intent_fallback_preserving_plus_and_blocking_xss() {
        let ok = "intent://scan/#Intent;scheme=zxing;S.browser_fallback_url=https%3A%2F%2Fexample.com%2Fa%2Bb%3Fq%3D1+2;end";
        assert_eq!(
            extract_intent_fallback_url(ok),
            "https://example.com/a+b?q=1+2"
        );
        let xss = "intent://x/#Intent;S.browser_fallback_url=javascript%3Aalert(1);end";
        assert_eq!(extract_intent_fallback_url(xss), "");
        let outside_block = "intent://S.browser_fallback_url=https://evil.com/#Intent;end";
        assert_eq!(extract_intent_fallback_url(outside_block), "");
    }

    #[test]
    fn sanitizes_qr_payload_against_malicious_schemes() {
        assert_eq!(
            sanitize_qr_payload("http://example.com/promo"),
            "URL\nhttps://example.com/promo"
        );
        assert_eq!(
            sanitize_qr_payload("javascript:alert(document.cookie)"),
            "TEXT\njavascript:alert(document.cookie)"
        );
        assert_eq!(
            sanitize_qr_payload("file:///etc/passwd"),
            "TEXT\nfile:///etc/passwd"
        );
        assert_eq!(
            sanitize_qr_payload("WIFI:T:WPA;S:MyNet;P:1234;;"),
            "TEXT\nWIFI:T:WPA;S:MyNet;P:1234;;"
        );
    }

    #[test]
    fn extracts_registrable_domain_respecting_psl() {
        assert_eq!(
            extract_registrable_domain("https://accounts.google.com/signin"),
            "google.com"
        );
        assert_eq!(
            extract_registrable_domain("mail.yahoo.co.uk"),
            "yahoo.co.uk"
        );
        assert_eq!(extract_registrable_domain("co.uk"), "");
        assert_eq!(extract_registrable_domain("github.io"), "");
        assert_eq!(
            extract_registrable_domain("alice.github.io"),
            "alice.github.io"
        );
        assert_eq!(
            extract_registrable_domain("app.alice.github.io"),
            "alice.github.io"
        );
        assert_eq!(extract_registrable_domain("http://127.0.0.1:8080/"), "");
    }
}
