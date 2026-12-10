use url::Url;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UserscriptMeta {
    pub name: String,
    pub version: String,
    pub description: String,
    pub run_at_start: bool,
    pub matches: Vec<String>,
    pub includes: Vec<String>,
    pub excludes: Vec<String>,
}

/// Parses standard `==UserScript== ... ==/UserScript==` metadata header cleanly.
pub fn parse_metadata(code: &str) -> UserscriptMeta {
    let mut meta = UserscriptMeta {
        name: "Untitled Script".to_string(),
        version: "1.0".to_string(),
        description: String::new(),
        run_at_start: false,
        matches: Vec::new(),
        includes: Vec::new(),
        excludes: Vec::new(),
    };

    let mut in_header = false;
    for raw_line in code.lines().take(200) {
        let line = raw_line.trim();
        if line.contains("==UserScript==") {
            in_header = true;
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
        let (key, val) = match after_at.split_once(char::is_whitespace) {
            Some((k, v)) => (k.trim(), v.trim()),
            None => continue,
        };
        if val.is_empty() {
            continue;
        }
        match key {
            "name" if meta.name == "Untitled Script" => meta.name = val.chars().take(80).collect(),
            "version" => meta.version = val.chars().take(24).collect(),
            "description" if meta.description.is_empty() => {
                meta.description = val.chars().take(200).collect()
            }
            "match" => meta.matches.push(val.to_string()),
            "include" => meta.includes.push(val.to_string()),
            "exclude" | "exclude-match" => meta.excludes.push(val.to_string()),
            "run-at" => {
                if val.eq_ignore_ascii_case("document-start") {
                    meta.run_at_start = true;
                }
            }
            _ => {}
        }
    }
    meta
}

pub fn parse_metadata_tsv(code: &str) -> String {
    let m = parse_metadata(code);
    let clean = |s: &str| s.replace(['\t', '\r', '\n'], " ");
    format!(
        "{}\t{}\t{}\t{}\t{}\t{}\t{}",
        clean(&m.name),
        clean(&m.version),
        clean(&m.description),
        if m.run_at_start { 1 } else { 0 },
        m.matches.join("\n"),
        m.includes.join("\n"),
        m.excludes.join("\n")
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
        "*" => url.scheme() == "http" || url.scheme() == "https",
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
    let host_ok = if host_pat == "*" {
        true
    } else if let Some(sub) = host_pat.strip_prefix("*.") {
        host.eq_ignore_ascii_case(sub)
            || (host.len() > sub.len() + 1
                && host[..host.len() - sub.len()].ends_with('.')
                && host[host.len() - sub.len()..].eq_ignore_ascii_case(sub))
    } else {
        host.eq_ignore_ascii_case(host_pat)
    };
    if !host_ok {
        return false;
    }
    let full_path = match url.query() {
        Some(q) => format!("{}?{}", url.path().trim_start_matches('/'), q),
        None => url.path().trim_start_matches('/').to_string(),
    };
    match_wildcard_glob(path_pat, &full_path)
}

fn matches_include_or_exclude(rule: &str, url_str: &str) -> bool {
    let r = rule.trim();
    if r.is_empty() {
        return false;
    }
    if r.starts_with('/') && r.ends_with('/') && r.len() >= 2 {
        let mut inner = r[1..r.len() - 1]
            .replace(r"\/", "/")
            .replace(r"\.", ".")
            .replace(".*", "*")
            .replace(".+", "*");
        let anchored_start = inner.starts_with('^');
        let anchored_end = inner.ends_with('$');
        inner = inner.trim_start_matches('^').trim_end_matches('$').to_string();
        let glob = match (anchored_start, anchored_end) {
            (true, true) => inner,
            (true, false) => format!("{inner}*"),
            (false, true) => format!("*{inner}"),
            (false, false) => format!("*{inner}*"),
        };
        return match_wildcard_glob(&glob, url_str);
    }
    match_wildcard_glob(r, url_str)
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
        if matches_chrome_pattern(ex, &parsed) || matches_include_or_exclude(ex, url_str) {
            return false;
        }
    }

    let mut has_positive = false;
    for m in match_lines.lines().map(str::trim).filter(|s| !s.is_empty()) {
        has_positive = true;
        if matches_chrome_pattern(m, &parsed) {
            return true;
        }
    }
    for inc in include_lines.lines().map(str::trim).filter(|s| !s.is_empty()) {
        has_positive = true;
        if matches_include_or_exclude(inc, url_str) {
            return true;
        }
    }
    !has_positive && false
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_header_and_matches_wildcards_regex_and_excludes() {
        let src = r#"
// ==UserScript==
// @name        VN Reader Enhancer
// @version     1.4
// @description Clean navigation helper
// @match       *://*.truyen.example.com/*
// @include     /^https:\/\/news\.example\.vn\/article\/.*/
// @exclude     *://*.truyen.example.com/login*
// @run-at      document-start
// ==/UserScript==
console.log('hi');
"#;
        let meta = parse_metadata(src);
        assert_eq!(meta.name, "VN Reader Enhancer");
        assert_eq!(meta.version, "1.4");
        assert!(meta.run_at_start);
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
    }
}
