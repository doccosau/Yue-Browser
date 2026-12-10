use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use adblock::Engine;
use arc_swap::ArcSwap;
use once_cell::sync::Lazy;
use std::sync::Arc;

use crate::scriptlets;

static ENGINE: Lazy<ArcSwap<Engine>> = Lazy::new(|| {
    let mut eng = Engine::default();
    scriptlets::install_all_resources(&mut eng);
    ArcSwap::from_pointee(eng)
});

static CUSTOM_ENGINE: Lazy<ArcSwap<Engine>> = Lazy::new(|| {
    let mut eng = Engine::default();
    scriptlets::install_all_resources(&mut eng);
    ArcSwap::from_pointee(eng)
});

/// Compile ABP/uBO/Hosts filter text into a fresh adblock-rust Engine and swap atomically (lock-free).
pub fn compile_and_load_rules(rules_text: &str) -> usize {
    compile_and_load_filter_sets(rules_text, "")
}

/// Compile separated trusted (official Brave / uAssets / bundled) and untrusted (3rd-party URL)
/// filter lists into ONE Engine while enforcing `PermissionMask` isolation on `trusted-*` scriptlets.
pub fn compile_and_load_filter_sets(trusted_text: &str, untrusted_text: &str) -> usize {
    let valid_lines = count_valid_rules(trusted_text) + count_valid_rules(untrusted_text);
    let mut filter_set = FilterSet::new(false);
    if !trusted_text.trim().is_empty() {
        filter_set.add_filter_list(
            trusted_text.to_string(),
            ParseOptions {
                permissions: scriptlets::PERMISSION_TRUSTED,
                ..Default::default()
            },
        );
    }
    if !untrusted_text.trim().is_empty() {
        filter_set.add_filter_list(untrusted_text.to_string(), ParseOptions::default());
    }
    let mut engine = Engine::new_with_filter_set(filter_set);
    scriptlets::install_all_resources(&mut engine);
    ENGINE.store(Arc::new(engine));
    valid_lines
}

/// Compile user manual rules + Element Blocker rules into the separate CUSTOM_ENGINE
/// so adding custom rules NEVER wipes out the bundled/subscribed main filter lists!
pub fn compile_and_load_custom_rules(rules_text: &str) -> usize {
    let valid_lines = count_valid_rules(rules_text);
    let mut filter_set = FilterSet::new(false);
    if !rules_text.trim().is_empty() {
        filter_set.add_filter_list(
            rules_text.to_string(),
            ParseOptions {
                permissions: scriptlets::PERMISSION_TRUSTED,
                ..Default::default()
            },
        );
    }
    let mut engine = Engine::new_with_filter_set(filter_set);
    scriptlets::install_all_resources(&mut engine);
    CUSTOM_ENGINE.store(Arc::new(engine));
    valid_lines
}

/// Deserialize pre-compiled FlatBuffers binary snapshot (`shields.dat`) in < 15 ms and swap atomically.
pub fn load_snapshot(bytes: &[u8]) -> bool {
    if bytes.is_empty() {
        return false;
    }
    let mut engine = Engine::default();
    if engine.deserialize(bytes).is_err() {
        return false;
    }
    scriptlets::install_all_resources(&mut engine);
    ENGINE.store(Arc::new(engine));
    true
}

/// Serialize the currently loaded Engine to a binary snapshot for instant cold start.
pub fn serialize_snapshot() -> Vec<u8> {
    let guard = ENGINE.load();
    guard.serialize()
}

/// Count valid non-comment rules in custom filter text.
pub fn count_valid_rules(rules_text: &str) -> usize {
    rules_text
        .lines()
        .map(str::trim)
        .filter(|s| !s.is_empty() && !s.starts_with('!') && !s.starts_with('['))
        .count()
}

/// Check a network request against Brave's adblock-rust Engine (custom user rules + main filter lists).
/// Returns:
/// - `""` if allowed (or explicitly whitelisted by a custom `@@` exception rule)
/// - `"BLOCK"` if blocked with empty response
/// - `"REDIRECT\t<data_uri>"` if matched a `$redirect=` surrogate
pub fn check_request(url: &str, source_url: &str, request_type: &str) -> String {
    let req = match Request::new(url, source_url, request_type, "GET") {
        Ok(r) => r,
        Err(_) => return String::new(),
    };
    let custom_guard = CUSTOM_ENGINE.load();
    let custom_res = custom_guard.check_network_request(&req);
    if custom_res.exception.is_some() {
        return String::new();
    }
    if custom_res.matched() {
        if let Some(redirect) = custom_res.redirect {
            return format!("REDIRECT\t{redirect}");
        }
        return "BLOCK".to_string();
    }

    let guard = ENGINE.load();
    let res = guard.check_network_request(&req);
    if !res.matched() {
        return String::new();
    }
    if let Some(redirect) = res.redirect {
        return format!("REDIRECT\t{redirect}");
    }
    "BLOCK".to_string()
}

trait MatchedExt {
    fn matched(&self) -> bool;
}
impl MatchedExt for adblock::blocker::BlockerResult {
    fn matched(&self) -> bool {
        self.filter.is_some() && self.exception.is_none()
    }
}

/// Sanitize cosmetic selectors against CSS injection (`}`, `@import`, `</style`).
fn is_safe_css_selector(sel: &str) -> bool {
    let s = sel.trim();
    !s.is_empty()
        && s.len() <= 220
        && !s.contains('{')
        && !s.contains('}')
        && !s.contains("@import")
        && !s.contains("</style")
}

/// Return domain-specific cosmetic CSS rules for the given page URL (main lists + user custom rules).
pub fn get_cosmetic_css(page_url: &str) -> String {
    let guard = ENGINE.load();
    let res = guard.url_cosmetic_resources(page_url);
    let custom_guard = CUSTOM_ENGINE.load();
    let custom_res = custom_guard.url_cosmetic_resources(page_url);
    build_css_from_sets(&res.hide_selectors, &custom_res.hide_selectors)
}

fn build_css_from_sets(
    main_set: &std::collections::HashSet<String>,
    custom_set: &std::collections::HashSet<String>,
) -> String {
    let total = main_set.len() + custom_set.len();
    if total == 0 {
        return String::new();
    }
    let mut css = String::with_capacity(total * 32);
    let mut batch: Vec<&str> = Vec::with_capacity(32);
    for sel in main_set.iter().chain(custom_set.iter()) {
        if is_safe_css_selector(sel) {
            batch.push(sel.as_str());
            if batch.len() >= 32 {
                css.push_str(&batch.join(","));
                css.push_str("{display:none!important;visibility:hidden!important;}\n");
                batch.clear();
            }
        }
    }
    if !batch.is_empty() {
        css.push_str(&batch.join(","));
        css.push_str("{display:none!important;visibility:hidden!important;}\n");
    }
    css
}

/// Return injected `##+js(...)` scriptlets for the given page URL (if any).
pub fn get_cosmetic_scriptlets(page_url: &str) -> String {
    let guard = ENGINE.load();
    let res = guard.url_cosmetic_resources(page_url);
    let custom_guard = CUSTOM_ENGINE.load();
    let custom_res = custom_guard.url_cosmetic_resources(page_url);
    merge_scriptlets(&res.injected_script, &custom_res.injected_script)
}

fn merge_scriptlets(main_js: &str, custom_js: &str) -> String {
    if custom_js.is_empty() {
        main_js.to_string()
    } else if main_js.is_empty() {
        custom_js.to_string()
    } else {
        format!("{main_js}\n{custom_js}")
    }
}

fn push_json_str(out: &mut String, s: &str) {
    out.push('"');
    for ch in s.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => {
                use std::fmt::Write;
                let _ = write!(out, "\\u{:04x}", c as u32);
            }
            c => out.push(c),
        }
    }
    out.push('"');
}

/// Single-call bundle returning sanitized cosmetic CSS, uBO `+js(...)` scriptlets, AND
/// JSON-encoded procedural actions (`:has-text`, `:upward`, `:has`, `:style()`, etc.) for a page URL.
pub fn get_cosmetic_bundle_json(page_url: &str) -> String {
    let guard = ENGINE.load();
    let res = guard.url_cosmetic_resources(page_url);
    let custom_guard = CUSTOM_ENGINE.load();
    let custom_res = custom_guard.url_cosmetic_resources(page_url);

    let css = build_css_from_sets(&res.hide_selectors, &custom_res.hide_selectors);
    let js = merge_scriptlets(&res.injected_script, &custom_res.injected_script);

    let mut proc_items: Vec<&str> = Vec::new();
    for p in res.procedural_actions.iter().chain(custom_res.procedural_actions.iter()) {
        let trimmed = p.trim();
        if trimmed.starts_with('{') && trimmed.ends_with('}') {
            proc_items.push(trimmed);
        }
    }

    if css.is_empty() && js.is_empty() && proc_items.is_empty() {
        return String::new();
    }

    let mut out = String::with_capacity(css.len() + js.len() + proc_items.len() * 64 + 64);
    out.push_str("{\"css\":");
    push_json_str(&mut out, &css);
    out.push_str(",\"js\":");
    push_json_str(&mut out, &js);
    out.push_str(",\"proc\":[");
    for (idx, item) in proc_items.iter().enumerate() {
        if idx > 0 {
            out.push(',');
        }
        out.push_str(item);
    }
    out.push_str("]}");
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;

    static TEST_MUTEX: Mutex<()> = Mutex::new(());

    #[test]
    fn blocks_ads_respects_exceptions_and_redirects_and_snapshots() {
        let _lock = TEST_MUTEX.lock().unwrap();
        let sample = "\
! Sample rules
||doubleclick.net^
||ads.example.com^$script,3p
@@||safe.ads.example.com^$script
||tracker.vn/ad.js$redirect=noopjs
example.com##.ad-banner
example.com##.evil{background:url(x)}
";
        let count = compile_and_load_rules(sample);
        assert_eq!(count, 6);

        assert_eq!(
            check_request("https://doubleclick.net/ad.js", "https://vnexpress.net/", "script"),
            "BLOCK"
        );
        assert_eq!(
            check_request("https://ads.example.com/a.js", "https://news.site/", "script"),
            "BLOCK"
        );
        assert_eq!(
            check_request("https://ads.example.com/logo.png", "https://news.site/", "image"),
            ""
        );
        assert_eq!(
            check_request("https://safe.ads.example.com/ok.js", "https://news.site/", "script"),
            ""
        );
        let redir = check_request("https://tracker.vn/ad.js", "https://news.site/", "script");
        assert!(redir.starts_with("REDIRECT\tdata:application/javascript;base64,"), "got: {redir}");

        let css = get_cosmetic_css("https://example.com/article");
        assert!(css.contains(".ad-banner"));
        assert!(!css.contains("background:url"));

        let snap = serialize_snapshot();
        assert!(!snap.is_empty());
        assert!(load_snapshot(&snap));
        assert_eq!(
            check_request("https://doubleclick.net/ad.js", "https://vnexpress.net/", "script"),
            "BLOCK"
        );
    }

    #[test]
    fn executes_ubo_scriptlets_procedural_and_permission_isolation() {
        let _lock = TEST_MUTEX.lock().unwrap();
        let trusted = "\
m.youtube.com##+js(set, ytInitialPlayerResponse.adPlacements, undefined)
m.youtube.com##+js(json-prune, adPlacements playerAds)
m.youtube.com##+js(trusted-rpfr, '\"adPlacements\"', '\"no_ads\"', player?)
m.youtube.com##.feed-item:has-text(Sponsored):upward(1)
";
        let untrusted = "\
evil.example##+js(trusted-rpfr, foo, bar)
evil.example##+js(aopr, adsEnabled)
";
        compile_and_load_filter_sets(trusted, untrusted);

        let bundle = get_cosmetic_bundle_json("https://m.youtube.com/watch?v=123");
        println!("YT BUNDLE SAMPLE: {bundle}");
        assert!(bundle.contains("yueSetConstant"), "missing set-constant in {bundle}");
        assert!(bundle.contains("yueJsonPrune"), "missing json-prune in {bundle}");
        assert!(bundle.contains("yueTrustedRpfr"), "missing trusted-rpfr in {bundle}");
        assert!(bundle.contains("has-text"), "missing procedural in {bundle}");

        // Snapshot round-trip must preserve PermissionMask for trusted-* scriptlets!
        let snap = serialize_snapshot();
        assert!(load_snapshot(&snap));
        let js_after_snap = get_cosmetic_scriptlets("https://m.youtube.com/watch?v=123");
        assert!(js_after_snap.contains("yueTrustedRpfr"), "snapshot lost trusted permission");

        // Untrusted 3rd-party list CANNOT inject trusted-rpfr, while standard aopr still works!
        let untrusted_js = get_cosmetic_scriptlets("https://evil.example/");
        assert!(!untrusted_js.contains("yueTrustedRpfr"), "security breach: untrusted list ran trusted-rpfr!");
        assert!(untrusted_js.contains("yueAopr"), "standard scriptlet should work");
    }
}
