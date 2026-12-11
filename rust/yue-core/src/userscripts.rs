use url::Url;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UserscriptMeta {
    pub name: String,
    pub version: String,
    pub description: String,
    pub run_at: String,
    pub matches: Vec<String>,
    pub includes: Vec<String>,
    pub excludes: Vec<String>,
    pub namespace: String,
    pub author: String,
    pub homepage_url: String,
    pub update_url: String,
    pub grants: Vec<String>,
    pub requires: Vec<String>,
    pub resources: Vec<String>,
    pub connects: Vec<String>,
    pub noframes: bool,
    pub unwrap: bool,
    pub has_header: bool,
}

fn clean_single_line(s: &str, max_chars: usize) -> String {
    s.chars()
        .take(max_chars)
        .map(|c| if c == '\t' || c == '\r' || c == '\n' { ' ' } else { c })
        .collect::<String>()
        .trim()
        .to_string()
}

fn clean_rule_line(s: &str) -> String {
    s.chars()
        .filter(|&c| c != '\t' && c != '\r' && c != '\n')
        .collect::<String>()
        .trim()
        .to_string()
}

/// Parses standard `==UserScript== ... ==/UserScript==` metadata header cleanly.
pub fn parse_metadata(code: &str) -> UserscriptMeta {
    let mut meta = UserscriptMeta {
        name: "Untitled Script".to_string(),
        version: "1.0".to_string(),
        description: String::new(),
        run_at: "document-end".to_string(),
        matches: Vec::new(),
        includes: Vec::new(),
        excludes: Vec::new(),
        namespace: String::new(),
        author: String::new(),
        homepage_url: String::new(),
        update_url: String::new(),
        grants: Vec::new(),
        requires: Vec::new(),
        resources: Vec::new(),
        connects: Vec::new(),
        noframes: false,
        unwrap: false,
        has_header: false,
    };

    let mut download_url = String::new();
    let mut update_meta_url = String::new();
    let mut in_header = false;

    for raw_line in code.lines().take(1500) {
        let line = raw_line.trim_start_matches('\u{FEFF}').trim();
        if line.contains("==UserScript==") {
            in_header = true;
            meta.has_header = true;
            continue;
        }
        if line.contains("==/UserScript==") {
            break;
        }
        if !in_header {
            continue;
        }
        let Some(rest) = line.strip_prefix("//") else {
            continue;
        };
        let rest = rest.trim();
        let Some(after_at) = rest.strip_prefix('@') else {
            continue;
        };
        let (key_raw, val_raw) = match after_at.split_once(char::is_whitespace) {
            Some((k, v)) => (k.trim(), v.trim()),
            None => (after_at.trim(), ""),
        };
        let key = key_raw.to_ascii_lowercase();
        match key.as_str() {
            "noframes" => {
                meta.noframes = true;
                continue;
            }
            "unwrap" => {
                meta.unwrap = true;
                continue;
            }
            _ => {}
        }
        if val_raw.is_empty() {
            continue;
        }
        match key.as_str() {
            "name" if meta.name == "Untitled Script" => {
                let c = clean_single_line(val_raw, 180);
                if !c.is_empty() {
                    meta.name = c;
                }
            }
            "version" => {
                let c = clean_single_line(val_raw, 48);
                if !c.is_empty() {
                    meta.version = c;
                }
            }
            "description" if meta.description.is_empty() => {
                meta.description = clean_single_line(val_raw, 600);
            }
            "namespace" if meta.namespace.is_empty() => {
                meta.namespace = clean_single_line(val_raw, 240);
            }
            "author" if meta.author.is_empty() => {
                meta.author = clean_single_line(val_raw, 120);
            }
            "homepageurl" | "homepage" | "website" | "supporturl" if meta.homepage_url.is_empty() => {
                meta.homepage_url = clean_single_line(val_raw, 300);
            }
            "downloadurl" if download_url.is_empty() => {
                download_url = clean_single_line(val_raw, 400);
            }
            "updateurl" if update_meta_url.is_empty() => {
                update_meta_url = clean_single_line(val_raw, 400);
            }
            "match" => meta.matches.push(clean_rule_line(val_raw)),
            "include" => meta.includes.push(clean_rule_line(val_raw)),
            "exclude" | "exclude-match" => meta.excludes.push(clean_rule_line(val_raw)),
            "grant" => {
                let g = clean_rule_line(val_raw);
                if !g.is_empty() && !meta.grants.contains(&g) {
                    meta.grants.push(g);
                }
            }
            "require" => {
                let r = clean_rule_line(val_raw);
                if !r.is_empty() && !meta.requires.contains(&r) {
                    meta.requires.push(r);
                }
            }
            "resource" => {
                if let Some((r_name, r_url)) = val_raw.split_once(char::is_whitespace) {
                    let rn = clean_rule_line(r_name);
                    let ru = clean_rule_line(r_url);
                    if !rn.is_empty() && !ru.is_empty() {
                        meta.resources.push(format!("{rn} {ru}"));
                    }
                }
            }
            "connect" => {
                let c = clean_rule_line(val_raw);
                if !c.is_empty() && !meta.connects.contains(&c) {
                    meta.connects.push(c);
                }
            }
            "run-at" => {
                meta.run_at = match val_raw.to_ascii_lowercase().as_str() {
                    "document-start" => "document-start".to_string(),
                    "document-body" => "document-body".to_string(),
                    "document-idle" => "document-idle".to_string(),
                    "context-menu" | "document-end" => "document-end".to_string(),
                    _ => "document-end".to_string(),
                };
            }
            _ => {}
        }
    }
    meta.update_url = if !download_url.is_empty() {
        download_url
    } else {
        update_meta_url
    };
    meta
}

pub fn parse_metadata_tsv(code: &str) -> String {
    let m = parse_metadata(code);
    let mut flags = Vec::new();
    if m.noframes {
        flags.push("noframes");
    }
    if m.unwrap {
        flags.push("unwrap");
    }
    format!(
        "{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}",
        m.name,
        m.version,
        m.description,
        m.run_at,
        m.matches.join("\n"),
        m.includes.join("\n"),
        m.excludes.join("\n"),
        m.namespace,
        m.author,
        m.homepage_url,
        m.update_url,
        m.grants.join("\n"),
        m.requires.join("\n"),
        m.resources.join("\n"),
        m.connects.join("\n"),
        flags.join(","),
        if m.has_header { 1 } else { 0 }
    )
}

fn match_wildcard_glob(pattern: &str, text: &str) -> bool {
    if pattern == "*" || pattern == "<all_urls>" {
        return true;
    }
    let p = pattern.as_bytes();
    let t = text.as_bytes();
    let (mut pi, mut ti) = (0usize, 0usize);
    let mut star_pi: Option<usize> = None;
    let mut match_ti = 0usize;
    while ti < t.len() {
        if pi < p.len() && p[pi] == b'*' {
            star_pi = Some(pi);
            match_ti = ti;
            pi += 1;
        } else if pi < p.len() && p[pi] == t[ti] {
            pi += 1;
            ti += 1;
        } else if let Some(sp) = star_pi {
            pi = sp + 1;
            match_ti += 1;
            ti = match_ti;
        } else {
            return false;
        }
    }
    while pi < p.len() && p[pi] == b'*' {
        pi += 1;
    }
    pi == p.len()
}

fn match_host_pattern(host_pat: &str, host_target: &str) -> bool {
    if host_pat == "*" {
        return true;
    }
    if let Some(sub) = host_pat.strip_prefix("*.") {
        if let Some(base) = sub.strip_suffix(".tld") {
            return matches_tld_host(base, host_target, true);
        }
        return host_target.eq_ignore_ascii_case(sub)
            || (host_target.len() > sub.len() + 1
                && host_target[..host_target.len() - sub.len()].ends_with('.')
                && host_target[host_target.len() - sub.len()..].eq_ignore_ascii_case(sub));
    }
    if let Some(base) = host_pat.strip_suffix(".tld") {
        return matches_tld_host(base, host_target, false);
    }
    host_target.eq_ignore_ascii_case(host_pat)
}

/// Evaluates Tampermonkey `.tld` magic suffix (e.g. `google.tld` matches `google.com`, `google.com.vn`).
fn matches_tld_host(base_domain: &str, host_target: &str, allow_subdomains: bool) -> bool {
    let lower_host = host_target.to_ascii_lowercase();
    let base_no_port = lower_host.split(':').next().unwrap_or("");
    let lower_base = base_domain.to_ascii_lowercase();
    let needle = format!("{lower_base}.");
    let suffix_opt = if let Some(after) = base_no_port.strip_prefix(&needle) {
        Some(after)
    } else if allow_subdomains {
        let dot_needle = format!(".{needle}");
        base_no_port.find(&dot_needle).map(|idx| &base_no_port[idx + dot_needle.len()..])
    } else {
        None
    };
    let Some(tld) = suffix_opt else {
        return false;
    };
    if tld.is_empty() || tld.starts_with('.') || tld.ends_with('.') {
        return false;
    }
    let parts: Vec<&str> = tld.split('.').collect();
    if parts.is_empty() || parts.len() > 2 {
        return false;
    }
    if parts.len() == 2 && (parts[0].len() > 3 || parts[1].len() > 3) {
        return false;
    }
    parts
        .iter()
        .all(|seg| !seg.is_empty() && seg.len() <= 12 && seg.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-'))
}

/// Evaluates Chrome/Tampermonkey `@match` (`scheme://host/path`) pattern against a parsed `Url`.
fn matches_chrome_pattern(pat: &str, url: &Url) -> bool {
    let pat = pat.trim();
    if pat.is_empty() {
        return false;
    }
    if pat == "<all_urls>" || pat == "*" {
        return matches!(url.scheme(), "http" | "https");
    }
    let Some((scheme_pat, after_scheme)) = pat.split_once("://") else {
        return false;
    };
    let scheme_ok = match scheme_pat {
        "*" | "http*" => url.scheme() == "http" || url.scheme() == "https",
        s => url.scheme().eq_ignore_ascii_case(s),
    };
    if !scheme_ok {
        return false;
    }
    let (host_pat, path_pat) = match after_scheme.split_once('/') {
        Some((h, p)) => (h, p),
        None => (after_scheme, "*"),
    };
    let Some(host) = url.host_str() else {
        return false;
    };
    let host_with_port = match url.port() {
        Some(p) => format!("{host}:{p}"),
        None => host.to_string(),
    };
    let host_target = if host_pat.contains(':') {
        host_with_port.as_str()
    } else {
        host
    };
    if !match_host_pattern(host_pat, host_target) {
        return false;
    }
    let full_path = match url.query() {
        Some(q) => format!("{}?{}", url.path().trim_start_matches('/'), q),
        None => url.path().trim_start_matches('/').to_string(),
    };
    match_wildcard_glob(path_pat, &full_path)
}

fn matches_include_or_exclude(rule: &str, url_str: &str, url: &Url) -> bool {
    let r = rule.trim();
    if r.is_empty() {
        return false;
    }
    if let Some(rest) = r.strip_prefix('/') {
        let (pattern, ci) = if let Some(inner) = rest.strip_suffix("/i") {
            (inner, true)
        } else if let Some(inner) = rest.strip_suffix('/') {
            (inner, false)
        } else {
            ("", false)
        };
        if !pattern.is_empty() {
            if let Ok(re) = regex::RegexBuilder::new(pattern)
                .case_insensitive(ci)
                .size_limit(256 * 1024)
                .build()
            {
                return re.is_match(url_str);
            }
            return false;
        }
    }
    if r.contains(".tld/") || r.ends_with(".tld") || r.contains(".tld*") {
        let normalized = r.trim_end_matches('*');
        if matches_chrome_pattern(normalized, url) {
            return true;
        }
        // Fallback .tld expansion for schemes like http*://www.google.tld/*
        if let Some((_, after)) = r.split_once("://") {
            let host_part = after.split('/').next().unwrap_or("");
            if let Some(tld_pos) = host_part.to_ascii_lowercase().find(".tld") {
                let prefix_host = &host_part[..tld_pos];
                let clean_base = prefix_host.strip_prefix("*.").unwrap_or(prefix_host).to_ascii_lowercase();
                if let Some(h) = url.host_str() {
                    let h_lower = h.to_ascii_lowercase();
                    if matches_tld_host(&clean_base, &h_lower, prefix_host.starts_with("*.")) {
                        if let Some(base_idx) = h_lower.find(&clean_base) {
                            let actual_tld = &h_lower[base_idx + clean_base.len()..];
                            let replaced = r.to_ascii_lowercase().replacen(".tld", actual_tld, 1);
                            if match_wildcard_glob(&replaced, url.as_str()) {
                                return true;
                            }
                        }
                    }
                }
            }
        }
    }
    let normalized_url = url.as_str();
    if !r.starts_with('/') && !r.contains("://") && r != "*" && r != "<all_urls>" {
        return match_wildcard_glob(&format!("*://{r}"), normalized_url);
    }
    match_wildcard_glob(r, normalized_url)
}

/// Returns true if `url_str` matches any `@match` or `@include` rule AND zero `@exclude` rules.
pub fn url_matches_script(
    url_str: &str,
    match_lines: &str,
    include_lines: &str,
    exclude_lines: &str,
) -> bool {
    let Ok(parsed) = Url::parse(url_str) else {
        return false;
    };
    if parsed.scheme() != "http" && parsed.scheme() != "https" {
        return false;
    }

    for ex in exclude_lines.lines().map(str::trim).filter(|s| !s.is_empty()) {
        if matches_chrome_pattern(ex, &parsed) || matches_include_or_exclude(ex, url_str, &parsed) {
            return false;
        }
    }

    for m in match_lines.lines().map(str::trim).filter(|s| !s.is_empty()) {
        if matches_chrome_pattern(m, &parsed) {
            return true;
        }
    }
    for inc in include_lines.lines().map(str::trim).filter(|s| !s.is_empty()) {
        if matches_include_or_exclude(inc, url_str, &parsed) {
            return true;
        }
    }
    false
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_header_and_matches_wildcards_regex_and_excludes() {
        let src = r#"
// ==UserScript==
// @name        VN Reader Enhancer
// @namespace   https://yue.tp.vn/scripts
// @version     1.4.2
// @author      DCS
// @description Clean navigation helper
// @homepageURL https://github.com/doccosau/Yue-Browser
// @downloadURL https://raw.githubusercontent.com/doccosau/Yue-Browser/main/test.user.js
// @match       *://*.truyen.example.com/*
// @include     /^https:\/\/news\.example\.vn\/article\/.*/
// @exclude     *://*.truyen.example.com/login*
// @grant       GM_addStyle
// @grant       GM_xmlhttpRequest
// @require     https://cdn.example.com/helper.js
// @resource    themeCss https://cdn.example.com/theme.css
// @connect     api.example.com
// @noframes
// @run-at      document-start
// ==/UserScript==
console.log('hi');
"#;
        let meta = parse_metadata(src);
        assert!(meta.has_header);
        assert_eq!(meta.name, "VN Reader Enhancer");
        assert_eq!(meta.namespace, "https://yue.tp.vn/scripts");
        assert_eq!(meta.version, "1.4.2");
        assert_eq!(meta.author, "DCS");
        assert_eq!(meta.run_at, "document-start");
        assert!(meta.noframes);
        assert!(!meta.unwrap);
        assert_eq!(meta.grants, vec!["GM_addStyle", "GM_xmlhttpRequest"]);
        assert_eq!(meta.requires, vec!["https://cdn.example.com/helper.js"]);
        assert_eq!(meta.resources, vec!["themeCss https://cdn.example.com/theme.css"]);
        assert_eq!(meta.connects, vec!["api.example.com"]);
        assert_eq!(meta.matches.len(), 1);
        assert_eq!(meta.includes.len(), 1);
        assert_eq!(meta.excludes.len(), 1);

        let m = meta.matches.join("\n");
        let inc = meta.includes.join("\n");
        let exc = meta.excludes.join("\n");

        assert!(url_matches_script("https://m.truyen.example.com/chap-1", &m, &inc, &exc));
        assert!(url_matches_script("https://truyen.example.com/chap-2", &m, &inc, &exc));
        assert!(url_matches_script("https://news.example.vn/article/123", &m, &inc, &exc));
        assert!(!url_matches_script("https://m.truyen.example.com/login?next=1", &m, &inc, &exc));
        assert!(!url_matches_script("https://eviltruyen.example.com/", &m, &inc, &exc));
        assert!(!url_matches_script("https://google.com/", &m, &inc, &exc));

        let port_match = "*://localhost:8080/*\nhttp://127.0.0.1:3000/app*";
        assert!(url_matches_script("http://localhost:8080/dashboard", port_match, "", ""));
        assert!(url_matches_script("http://127.0.0.1:3000/app/home", port_match, "", ""));
        assert!(!url_matches_script("http://localhost:9090/dashboard", port_match, "", ""));
        assert!(!url_matches_script("http://localhost/dashboard", port_match, "", ""));
    }

    #[test]
    fn parses_large_headers_and_matches_tld_and_run_at_idle() {
        let mut long_src = String::from("// ==UserScript==\n// @name Deep Header Script\n");
        for i in 0..260 {
            long_src.push_str(&format!("// @name:zz{i} Localized {i}\n"));
        }
        long_src.push_str("// @run-at document-idle\n// @match https://*.google.tld/search*\n// @unwrap\n// ==/UserScript==\n");
        let meta = parse_metadata(&long_src);
        assert!(meta.has_header);
        assert_eq!(meta.run_at, "document-idle");
        assert!(meta.unwrap);
        assert_eq!(meta.matches, vec!["https://*.google.tld/search*"]);

        let m = meta.matches.join("\n");
        assert!(url_matches_script("https://www.google.com.vn/search?q=yue", &m, "", ""));
        assert!(url_matches_script("https://google.co.jp/search?q=yue", &m, "", ""));
        assert!(!url_matches_script("https://google.attacker.example.com/search?q=yue", &m, "", ""));
        assert!(url_matches_script("https://google.com", "", "https://google.tld/*", ""));
        assert!(url_matches_script("https://www.Google.co.uk/test", "", "*://*.Google.tld/*", ""));
        assert_eq!(parse_metadata_tsv(&long_src).split('\t').count(), 17);
    }
}
