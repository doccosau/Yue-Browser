use adblock::resources::{MimeType, PermissionMask, Resource, ResourceType};
use adblock::Engine;

pub const PERMISSION_TRUSTED: PermissionMask = PermissionMask::from_bits(1);

fn b64_encode(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(((input.len() + 2) / 3) * 4);
    let mut i = 0;
    while i < input.len() {
        let b0 = input[i] as u32;
        let b1 = if i + 1 < input.len() { input[i + 1] as u32 } else { 0 };
        let b2 = if i + 2 < input.len() { input[i + 2] as u32 } else { 0 };
        let triple = (b0 << 16) | (b1 << 8) | b2;
        out.push(TABLE[((triple >> 18) & 0x3F) as usize] as char);
        out.push(TABLE[((triple >> 12) & 0x3F) as usize] as char);
        out.push(if i + 1 < input.len() {
            TABLE[((triple >> 6) & 0x3F) as usize] as char
        } else {
            '='
        });
        out.push(if i + 2 < input.len() {
            TABLE[(triple & 0x3F) as usize] as char
        } else {
            '='
        });
        i += 3;
    }
    out
}

fn res_js(name: &str, aliases: &[&str], js: &str, perm: PermissionMask) -> Resource {
    debug_assert!(
        js.starts_with("function "),
        "adblock-rust requires scriptlet JS to start with `function <name>(`: {name}"
    );
    Resource {
        name: name.to_string(),
        aliases: aliases.iter().map(|s| (*s).to_string()).collect(),
        kind: ResourceType::Template,
        content: b64_encode(js.as_bytes()),
        dependencies: Vec::new(),
        permission: perm,
    }
}

/// Installs BOTH uBO redirect surrogates AND full uBO/Brave `+js(...)` scriptlet implementations
/// into `engine`. Trusted scriptlets (`trusted-*`) require `PERMISSION_TRUSTED` (`Bit 0`).
pub fn install_all_resources(engine: &mut Engine) {
    let gif_1x1_b64 = "R0lGODlhAQABAAAAACH5BAEKAAEALAAAAAABAAEAAAICTAEAOw==";
    let empty_js_b64 = "Ly8geXVlLW5vb3AK"; // "// yue-noop\n"
    let empty_css_b64 = "Lyogbm9vcCAqLw=="; // "/* noop */"
    let empty_txt_b64 = "";

    let redirect_specs: &[(&str, &[&str], MimeType, &str)] = &[
        (
            "noopjs",
            &[
                "noop.js",
                "googlesyndication_adsbygoogle.js",
                "google-analytics_analytics.js",
                "google-analytics_ga.js",
                "googletagmanager_gtm.js",
                "doubleclick_instream_ad_status.js",
                "amazon_apstag.js",
                "scorecardresearch_beacon.js",
                "hd-main.js",
            ],
            MimeType::ApplicationJavascript,
            empty_js_b64,
        ),
        ("noopcss", &["noop.css"], MimeType::TextCss, empty_css_b64),
        (
            "nooptext",
            &["noop.txt", "noopframe", "empty"],
            MimeType::TextPlain,
            empty_txt_b64,
        ),
        (
            "1x1.gif",
            &["2x2.png", "3x2.png", "32x32.png"],
            MimeType::ImageGif,
            gif_1x1_b64,
        ),
    ];

    let mut resources = Vec::with_capacity(redirect_specs.len() + 30);
    for (name, aliases, mime, b64) in redirect_specs {
        resources.push(Resource {
            name: (*name).to_string(),
            aliases: aliases.iter().map(|s| (*s).to_string()).collect(),
            kind: ResourceType::Mime(mime.clone()),
            content: (*b64).to_string(),
            dependencies: Vec::new(),
            permission: PermissionMask::default(),
        });
    }

    let p0 = PermissionMask::default();
    let pt = PERMISSION_TRUSTED;

    // 1. set-constant / set
    resources.push(res_js(
        "set-constant.js",
        &["set.js", "set-constant", "set"],
        r#"function yueSetConstant(prop, val) {
  if (!prop) return;
  function resolveVal(v) {
    if (v === 'undefined') return undefined;
    if (v === 'null') return null;
    if (v === 'true') return true;
    if (v === 'false') return false;
    if (v === 'noopFunc') return function(){};
    if (v === 'trueFunc') return function(){ return true; };
    if (v === 'falseFunc') return function(){ return false; };
    if (v === 'noopPromiseResolve') return function(){ return Promise.resolve(); };
    if (v === 'noopPromiseReject') return function(){ return Promise.reject(); };
    if (v === 'emptyObj') return {};
    if (v === 'emptyArr') return [];
    if (v === 'emptyStr' || v === "''" || v === '""') return '';
    if (v === 'NaN') return NaN;
    if (/^-?\d+(\.\d+)?$/.test(v)) return parseFloat(v);
    return v;
  }
  var targetVal = resolveVal(val);
  var parts = prop.split('.');
  function trap(obj, idx) {
    if (!obj || typeof obj !== 'object') return;
    var key = parts[idx];
    if (idx === parts.length - 1) {
      try {
        Object.defineProperty(obj, key, {
          configurable: true,
          enumerable: true,
          get: function(){ return targetVal; },
          set: function(){}
        });
      } catch(_) {}
      return;
    }
    var cur = obj[key];
    if (cur && typeof cur === 'object') { trap(cur, idx + 1); }
    var holder = cur;
    try {
      Object.defineProperty(obj, key, {
        configurable: true,
        enumerable: true,
        get: function(){ return holder; },
        set: function(next){
          if (next && typeof next === 'object') trap(next, idx + 1);
          holder = next;
        }
      });
    } catch(_) {}
  }
  trap(window, 0);
}"#,
        p0,
    ));

    // 2. abort-on-property-read / aopr
    resources.push(res_js(
        "abort-on-property-read.js",
        &["aopr.js", "abort-on-property-read", "aopr"],
        r#"function yueAopr(prop) {
  if (!prop) return;
  var magic = 'yue_abort_' + Math.random().toString(36).slice(2);
  var origOnErr = window.onerror;
  window.onerror = function(msg) {
    if (typeof msg === 'string' && msg.indexOf(magic) !== -1) return true;
    if (typeof origOnErr === 'function') return origOnErr.apply(this, arguments);
  };
  var parts = prop.split('.');
  function trap(obj, idx) {
    if (!obj || typeof obj !== 'object') return;
    var k = parts[idx];
    if (idx === parts.length - 1) {
      try {
        Object.defineProperty(obj, k, {
          configurable: true,
          get: function(){ throw new ReferenceError(magic); },
          set: function(){}
        });
      } catch(_) {}
      return;
    }
    var val = obj[k];
    if (val && typeof val === 'object') trap(val, idx + 1);
    try {
      Object.defineProperty(obj, k, {
        configurable: true,
        get: function(){ return val; },
        set: function(n){ val = n; if (n && typeof n === 'object') trap(n, idx + 1); }
      });
    } catch(_) {}
  }
  trap(window, 0);
}"#,
        p0,
    ));

    // 3. abort-on-property-write / aopw
    resources.push(res_js(
        "abort-on-property-write.js",
        &["aopw.js", "abort-on-property-write", "aopw"],
        r#"function yueAopw(prop) {
  if (!prop) return;
  var magic = 'yue_abortw_' + Math.random().toString(36).slice(2);
  var origOnErr = window.onerror;
  window.onerror = function(msg) {
    if (typeof msg === 'string' && msg.indexOf(magic) !== -1) return true;
    if (typeof origOnErr === 'function') return origOnErr.apply(this, arguments);
  };
  var parts = prop.split('.');
  function trap(obj, idx) {
    if (!obj || typeof obj !== 'object') return;
    var k = parts[idx];
    if (idx === parts.length - 1) {
      try {
        Object.defineProperty(obj, k, {
          configurable: true,
          get: function(){ return undefined; },
          set: function(){ throw new ReferenceError(magic); }
        });
      } catch(_) {}
      return;
    }
    var val = obj[k];
    if (val && typeof val === 'object') trap(val, idx + 1);
    try {
      Object.defineProperty(obj, k, {
        configurable: true,
        get: function(){ return val; },
        set: function(n){ val = n; if (n && typeof n === 'object') trap(n, idx + 1); }
      });
    } catch(_) {}
  }
  trap(window, 0);
}"#,
        p0,
    ));

    // 4. abort-current-script / acs
    resources.push(res_js(
        "abort-current-script.js",
        &["acs.js", "abort-current-inline-script.js", "abort-current-script", "acs"],
        r#"function yueAcs(prop, needle, context) {
  if (!prop) return;
  var magic = 'yue_acs_' + Math.random().toString(36).slice(2);
  function toRe(s) {
    if (!s) return null;
    try {
      if (s.charAt(0) === '/' && s.lastIndexOf('/') > 0) {
        var li = s.lastIndexOf('/');
        return new RegExp(s.slice(1, li), s.slice(li + 1));
      }
      return new RegExp(s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
    } catch(_) { return null; }
  }
  var reNeedle = toRe(needle);
  var reCtx = toRe(context);
  var origOnErr = window.onerror;
  window.onerror = function(msg) {
    if (typeof msg === 'string' && msg.indexOf(magic) !== -1) return true;
    if (typeof origOnErr === 'function') return origOnErr.apply(this, arguments);
  };
  function shouldAbort() {
    var cs = document.currentScript;
    if (!cs) return false;
    var txt = cs.textContent || '';
    if (reNeedle && !reNeedle.test(txt)) return false;
    if (reCtx) {
      try { throw new Error(); } catch(e) { if (!reCtx.test(e.stack || '')) return false; }
    }
    return true;
  }
  var parts = prop.split('.');
  function trap(obj, idx) {
    if (!obj || typeof obj !== 'object') return;
    var k = parts[idx];
    if (idx === parts.length - 1) {
      var cur = obj[k];
      try {
        Object.defineProperty(obj, k, {
          configurable: true,
          get: function(){ if (shouldAbort()) throw new ReferenceError(magic); return cur; },
          set: function(v){ if (shouldAbort()) throw new ReferenceError(magic); cur = v; }
        });
      } catch(_) {}
      return;
    }
    var val = obj[k];
    if (val && typeof val === 'object') trap(val, idx + 1);
  }
  trap(window, 0);
}"#,
        p0,
    ));

    // 5. abort-on-stack-trace / aost
    resources.push(res_js(
        "abort-on-stack-trace.js",
        &["aost.js", "abort-on-stack-trace", "aost"],
        r#"function yueAost(prop, stackNeedle) {
  if (!prop || !stackNeedle) return;
  var re = null;
  try {
    re = stackNeedle.charAt(0) === '/' && stackNeedle.lastIndexOf('/') > 0
      ? new RegExp(stackNeedle.slice(1, stackNeedle.lastIndexOf('/')), stackNeedle.slice(stackNeedle.lastIndexOf('/') + 1))
      : new RegExp(stackNeedle.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
  } catch(_) { return; }
  var magic = 'yue_aost_' + Math.random().toString(36).slice(2);
  var origErr = window.onerror;
  window.onerror = function(m) {
    if (typeof m === 'string' && m.indexOf(magic) !== -1) return true;
    if (typeof origErr === 'function') return origErr.apply(this, arguments);
  };
  var parts = prop.split('.');
  var obj = window;
  for (var i = 0; i < parts.length - 1 && obj; i++) obj = obj[parts[i]];
  if (!obj) return;
  var k = parts[parts.length - 1];
  var cur = obj[k];
  try {
    Object.defineProperty(obj, k, {
      configurable: true,
      get: function() {
        try { throw new Error(); } catch(e) { if (re.test(e.stack || '')) throw new ReferenceError(magic); }
        return cur;
      },
      set: function(v) { cur = v; }
    });
  } catch(_) {}
}"#,
        p0,
    ));

    // 6. addEventListener-defuser / aeld
    resources.push(res_js(
        "addEventListener-defuser.js",
        &["aeld.js", "prevent-addEventListener.js", "addEventListener-defuser", "aeld"],
        r#"function yueAeld(typeArg, patternArg) {
  function toRe(s) {
    if (!s) return /.*/;
    try {
      if (s.charAt(0) === '/' && s.lastIndexOf('/') > 0) {
        var li = s.lastIndexOf('/');
        return new RegExp(s.slice(1, li), s.slice(li + 1));
      }
      return new RegExp(s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
    } catch(_) { return null; }
  }
  var reType = toRe(typeArg), reFn = toRe(patternArg);
  if (!reType || !reFn) return;
  var orig = EventTarget.prototype.addEventListener;
  EventTarget.prototype.addEventListener = function(type, fn, opts) {
    try {
      var fnStr = typeof fn === 'function' ? Function.prototype.toString.call(fn) : String(fn);
      if (reType.test(String(type)) && reFn.test(fnStr)) return;
    } catch(_) {}
    return orig.apply(this, arguments);
  };
}"#,
        p0,
    ));

    // 7. no-setTimeout-if / nostif
    resources.push(res_js(
        "no-setTimeout-if.js",
        &["nostif.js", "setTimeout-defuser.js", "no-setTimeout-if", "nostif"],
        r#"function yueNostif(needle, delayMatch) {
  function toRe(s) {
    if (!s) return /.*/;
    try {
      if (s.charAt(0) === '/' && s.lastIndexOf('/') > 0) {
        var li = s.lastIndexOf('/');
        return new RegExp(s.slice(1, li), s.slice(li + 1));
      }
      return new RegExp(s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
    } catch(_) { return null; }
  }
  var re = toRe(needle);
  if (!re) return;
  var neg = needle && needle.charAt(0) === '!';
  if (neg) re = toRe(needle.slice(1)) || re;
  var orig = window.setTimeout;
  window.setTimeout = function(fn, delay) {
    var fnStr = typeof fn === 'function' ? Function.prototype.toString.call(fn) : String(fn);
    var matched = re.test(fnStr);
    if (neg) matched = !matched;
    var dOk = delayMatch === undefined || delayMatch === '' || String(delay) === String(delayMatch);
    if (matched && dOk) return 0;
    return orig.apply(this, arguments);
  };
}"#,
        p0,
    ));

    // 8. no-setInterval-if / nosiif
    resources.push(res_js(
        "no-setInterval-if.js",
        &["nosiif.js", "setInterval-defuser.js", "no-setInterval-if", "nosiif"],
        r#"function yueNosiif(needle, delayMatch) {
  function toRe(s) {
    if (!s) return /.*/;
    try {
      if (s.charAt(0) === '/' && s.lastIndexOf('/') > 0) {
        var li = s.lastIndexOf('/');
        return new RegExp(s.slice(1, li), s.slice(li + 1));
      }
      return new RegExp(s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
    } catch(_) { return null; }
  }
  var re = toRe(needle);
  if (!re) return;
  var orig = window.setInterval;
  window.setInterval = function(fn, delay) {
    var fnStr = typeof fn === 'function' ? Function.prototype.toString.call(fn) : String(fn);
    var dOk = delayMatch === undefined || delayMatch === '' || String(delay) === String(delayMatch);
    if (re.test(fnStr) && dOk) return 0;
    return orig.apply(this, arguments);
  };
}"#,
        p0,
    ));

    // 9. nano-setInterval-booster / nano-sib
    resources.push(res_js(
        "nano-setInterval-booster.js",
        &["nano-sib.js", "nano-setInterval-booster", "nano-sib"],
        r#"function yueNanoSib(needle, delayMatch, boostRatio) {
  var orig = window.setInterval;
  var ratio = parseFloat(boostRatio) || 0.05;
  window.setInterval = function(fn, delay) {
    var fnStr = typeof fn === 'function' ? Function.prototype.toString.call(fn) : String(fn);
    var matchNeedle = !needle || fnStr.indexOf(needle) !== -1;
    var matchDelay = !delayMatch || String(delay) === String(delayMatch);
    if (matchNeedle && matchDelay) {
      var args = Array.prototype.slice.call(arguments);
      args[1] = Math.max(1, Math.floor((Number(delay) || 1000) * ratio));
      return orig.apply(this, args);
    }
    return orig.apply(this, arguments);
  };
}"#,
        p0,
    ));

    // 10. nano-setTimeout-booster / nano-stb
    resources.push(res_js(
        "nano-setTimeout-booster.js",
        &["nano-stb.js", "nano-setTimeout-booster", "nano-stb"],
        r#"function yueNanoStb(needle, delayMatch, boostRatio) {
  var orig = window.setTimeout;
  var ratio = parseFloat(boostRatio) || 0.05;
  window.setTimeout = function(fn, delay) {
    var fnStr = typeof fn === 'function' ? Function.prototype.toString.call(fn) : String(fn);
    var matchNeedle = !needle || fnStr.indexOf(needle) !== -1;
    var matchDelay = !delayMatch || String(delay) === String(delayMatch);
    if (matchNeedle && matchDelay) {
      var args = Array.prototype.slice.call(arguments);
      args[1] = Math.max(1, Math.floor((Number(delay) || 1000) * ratio));
      return orig.apply(this, args);
    }
    return orig.apply(this, arguments);
  };
}"#,
        p0,
    ));

    // 11. no-window-open-if / nowoif
    resources.push(res_js(
        "no-window-open-if.js",
        &["nowoif.js", "window.open-defuser.js", "no-window-open-if", "nowoif"],
        r#"function yueNowoif(pattern) {
  var re = null;
  try {
    if (pattern) {
      re = pattern.charAt(0) === '/' && pattern.lastIndexOf('/') > 0
        ? new RegExp(pattern.slice(1, pattern.lastIndexOf('/')), pattern.slice(pattern.lastIndexOf('/') + 1))
        : new RegExp(pattern.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
    }
  } catch(_) {}
  var orig = window.open;
  window.open = function(url) {
    if (!re || re.test(String(url || ''))) {
      return { closed: true, close: function(){}, focus: function(){}, blur: function(){}, location: { href: '' } };
    }
    return orig.apply(this, arguments);
  };
}"#,
        p0,
    ));

    // 12. no-xhr-if
    resources.push(res_js(
        "no-xhr-if.js",
        &["no-xhr-if"],
        r#"function yueNoXhrIf(propsToMatch) {
  if (!propsToMatch) return;
  var origOpen = XMLHttpRequest.prototype.open;
  var origSend = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.open = function(m, u) {
    this.__yueUrl = String(u || '');
    return origOpen.apply(this, arguments);
  };
  XMLHttpRequest.prototype.send = function() {
    var u = this.__yueUrl || '';
    if (u.indexOf(propsToMatch) !== -1 || (propsToMatch.charAt(0) === '/' && (function(){ try { return new RegExp(propsToMatch.slice(1, propsToMatch.lastIndexOf('/'))).test(u); } catch(_){ return false; } })())) {
      try {
        Object.defineProperty(this, 'status', { get: function(){ return 200; } });
        Object.defineProperty(this, 'readyState', { get: function(){ return 4; } });
        Object.defineProperty(this, 'responseText', { get: function(){ return ''; } });
        Object.defineProperty(this, 'response', { get: function(){ return ''; } });
      } catch(_) {}
      return;
    }
    return origSend.apply(this, arguments);
  };
}"#,
        p0,
    ));

    // 13. no-fetch-if
    resources.push(res_js(
        "no-fetch-if.js",
        &["no-fetch-if"],
        r#"function yueNoFetchIf(propsToMatch, responseType) {
  if (!propsToMatch) return;
  var origFetch = window.fetch;
  window.fetch = function(input) {
    var u = typeof input === 'string' ? input : (input && input.url ? input.url : '');
    var matched = false;
    try {
      if (propsToMatch.charAt(0) === '/' && propsToMatch.lastIndexOf('/') > 0) {
        var li = propsToMatch.lastIndexOf('/');
        matched = new RegExp(propsToMatch.slice(1, li), propsToMatch.slice(li + 1)).test(u);
      } else {
        matched = u.indexOf(propsToMatch) !== -1;
      }
    } catch(_) {}
    if (matched) {
      var body = responseType === 'emptyObj' ? '{}' : (responseType === 'emptyArr' ? '[]' : '');
      return Promise.resolve(new Response(body, { status: 200 }));
    }
    return origFetch.apply(this, arguments);
  };
}"#,
        p0,
    ));

    // 14. json-prune
    resources.push(res_js(
        "json-prune.js",
        &["json-prune"],
        r#"function yueJsonPrune(rawPaths, rawReqPaths) {
  if (!rawPaths) return;
  var paths = rawPaths.trim().split(/\s+/);
  function prunePath(obj, segs, idx) {
    if (!obj || typeof obj !== 'object' || idx >= segs.length) return;
    var seg = segs[idx];
    if (seg === '[]' || seg === '[-]') {
      if (Array.isArray(obj)) {
        for (var i = 0; i < obj.length; i++) prunePath(obj[i], segs, idx + 1);
      }
      return;
    }
    if (idx === segs.length - 1) {
      if (Object.prototype.hasOwnProperty.call(obj, seg)) delete obj[seg];
      return;
    }
    if (obj[seg] && typeof obj[seg] === 'object') prunePath(obj[seg], segs, idx + 1);
  }
  function applyPrune(root) {
    if (!root || typeof root !== 'object') return root;
    if (rawReqPaths) {
      var reqs = rawReqPaths.trim().split(/\s+/);
      for (var r = 0; r < reqs.length; r++) {
        var c = root, ps = reqs[r].split('.'), ok = true;
        for (var j = 0; j < ps.length; j++) {
          if (!c || typeof c !== 'object' || !(ps[j] in c)) { ok = false; break; }
          c = c[ps[j]];
        }
        if (!ok) return root;
      }
    }
    for (var i = 0; i < paths.length; i++) {
      prunePath(root, paths[i].split('.'), 0);
    }
    return root;
  }
  var origParse = JSON.parse;
  JSON.parse = function() {
    var res = origParse.apply(this, arguments);
    return applyPrune(res);
  };
  var origRespJson = Response.prototype.json;
  Response.prototype.json = function() {
    return origRespJson.apply(this, arguments).then(function(d) { return applyPrune(d); });
  };
}"#,
        p0,
    ));

    // 15. json-prune-fetch-response
    resources.push(res_js(
        "json-prune-fetch-response.js",
        &["json-prune-fetch-response"],
        r#"function yueJsonPruneFetch(rawPaths, rawReqPaths, _mode, propsToMatch) {
  if (!rawPaths) return;
  var paths = rawPaths.trim().split(/\s+/);
  function prunePath(obj, segs, idx) {
    if (!obj || typeof obj !== 'object' || idx >= segs.length) return;
    var seg = segs[idx];
    if (seg === '[]' || seg === '[-]') {
      if (Array.isArray(obj)) {
        for (var i = 0; i < obj.length; i++) prunePath(obj[i], segs, idx + 1);
      }
      return;
    }
    if (idx === segs.length - 1) { delete obj[seg]; return; }
    if (obj[seg] && typeof obj[seg] === 'object') prunePath(obj[seg], segs, idx + 1);
  }
  var origFetch = window.fetch;
  window.fetch = function(input) {
    var u = typeof input === 'string' ? input : (input && input.url ? input.url : '');
    var p = origFetch.apply(this, arguments);
    if (propsToMatch) {
      var m = false;
      try {
        if (propsToMatch.charAt(0) === '/' && propsToMatch.lastIndexOf('/') > 0) {
          var li = propsToMatch.lastIndexOf('/');
          m = new RegExp(propsToMatch.slice(1, li), propsToMatch.slice(li + 1)).test(u);
        } else {
          m = u.indexOf(propsToMatch) !== -1;
        }
      } catch(_) {}
      if (!m) return p;
    }
    return p.then(function(resp) {
      try {
        if (!resp || !resp.ok) return resp;
        return resp.clone().text().then(function(txt) {
          var data = JSON.parse(txt);
          for (var i = 0; i < paths.length; i++) prunePath(data, paths[i].split('.'), 0);
          var hdr = new Headers(resp.headers);
          hdr.delete('content-length');
          return new Response(JSON.stringify(data), { status: resp.status, statusText: resp.statusText, headers: hdr });
        }).catch(function(){ return resp; });
      } catch(_) { return resp; }
    });
  };
}"#,
        p0,
    ));

    // 16. json-prune-xhr-response
    resources.push(res_js(
        "json-prune-xhr-response.js",
        &["json-prune-xhr-response"],
        r#"function yueJsonPruneXhr(rawPaths, _rawReq, _mode, propsToMatch) {
  if (!rawPaths) return;
  var paths = rawPaths.trim().split(/\s+/);
  function prunePath(obj, segs, idx) {
    if (!obj || typeof obj !== 'object' || idx >= segs.length) return;
    var seg = segs[idx];
    if (seg === '[]' || seg === '[-]') {
      if (Array.isArray(obj)) {
        for (var i = 0; i < obj.length; i++) prunePath(obj[i], segs, idx + 1);
      }
      return;
    }
    if (idx === segs.length - 1) { delete obj[seg]; return; }
    if (obj[seg] && typeof obj[seg] === 'object') prunePath(obj[seg], segs, idx + 1);
  }
  var origOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function(m, u) {
    this.__yueXhrUrl = String(u || '');
    return origOpen.apply(this, arguments);
  };
  var desc = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'responseText');
  if (desc && desc.get) {
    Object.defineProperty(XMLHttpRequest.prototype, 'responseText', {
      configurable: true,
      get: function() {
        var txt = desc.get.call(this);
        var u = this.__yueXhrUrl || '';
        if (propsToMatch && u.indexOf(propsToMatch) === -1) return txt;
        try {
          var data = JSON.parse(txt);
          for (var i = 0; i < paths.length; i++) prunePath(data, paths[i].split('.'), 0);
          return JSON.stringify(data);
        } catch(_) { return txt; }
      }
    });
  }
}"#,
        p0,
    ));

    // 17. trusted-replace-fetch-response / trusted-rpfr (TRUSTED)
    resources.push(res_js(
        "trusted-replace-fetch-response.js",
        &["trusted-rpfr.js", "trusted-replace-fetch-response", "trusted-rpfr"],
        r#"function yueTrustedRpfr(pattern, replacement, propsToMatch) {
  if (!pattern) return;
  var rePat = null, isRe = false;
  if (pattern.charAt(0) === '/' && pattern.lastIndexOf('/') > 0) {
    var li = pattern.lastIndexOf('/');
    try { rePat = new RegExp(pattern.slice(1, li), pattern.slice(li + 1) || 'g'); isRe = true; } catch(_) {}
  }
  var reProp = null;
  if (propsToMatch && propsToMatch.charAt(0) === '/' && propsToMatch.lastIndexOf('/') > 0) {
    var pli = propsToMatch.lastIndexOf('/');
    try { reProp = new RegExp(propsToMatch.slice(1, pli), propsToMatch.slice(pli + 1)); } catch(_) {}
  }
  var rep = replacement === undefined ? '' : replacement;
  var origFetch = window.fetch;
  window.fetch = function(input) {
    var u = typeof input === 'string' ? input : (input && input.url ? input.url : '');
    var p = origFetch.apply(this, arguments);
    if (propsToMatch) {
      var ok = reProp ? reProp.test(u) : (u.indexOf(propsToMatch) !== -1);
      if (!ok) return p;
    }
    return p.then(function(resp) {
      try {
        if (!resp || !resp.ok) return resp;
        return resp.clone().text().then(function(txt) {
          var next = isRe ? txt.replace(rePat, rep) : txt.split(pattern).join(rep);
          if (next === txt) return resp;
          var hdr = new Headers(resp.headers);
          hdr.delete('content-length');
          return new Response(next, { status: resp.status, statusText: resp.statusText, headers: hdr });
        }).catch(function(){ return resp; });
      } catch(_) { return resp; }
    });
  };
}"#,
        pt,
    ));

    // 18. trusted-replace-xhr-response (TRUSTED)
    resources.push(res_js(
        "trusted-replace-xhr-response.js",
        &["trusted-replace-xhr-response"],
        r#"function yueTrustedReplaceXhr(pattern, replacement, propsToMatch) {
  if (!pattern) return;
  var rePat = null, isRe = false;
  if (pattern.charAt(0) === '/' && pattern.lastIndexOf('/') > 0) {
    var li = pattern.lastIndexOf('/');
    try { rePat = new RegExp(pattern.slice(1, li), pattern.slice(li + 1) || 'g'); isRe = true; } catch(_) {}
  }
  var reProp = null;
  if (propsToMatch && propsToMatch.charAt(0) === '/' && propsToMatch.lastIndexOf('/') > 0) {
    var pli = propsToMatch.lastIndexOf('/');
    try { reProp = new RegExp(propsToMatch.slice(1, pli), propsToMatch.slice(pli + 1)); } catch(_) {}
  }
  var rep = replacement === undefined ? '' : replacement;
  var origOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function(m, u) {
    this.__yueXhrUrl2 = String(u || '');
    return origOpen.apply(this, arguments);
  };
  var desc = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'responseText');
  if (desc && desc.get) {
    Object.defineProperty(XMLHttpRequest.prototype, 'responseText', {
      configurable: true,
      get: function() {
        var txt = desc.get.call(this);
        var u = this.__yueXhrUrl2 || '';
        if (propsToMatch) {
          var ok = reProp ? reProp.test(u) : (u.indexOf(propsToMatch) !== -1);
          if (!ok) return txt;
        }
        return isRe ? txt.replace(rePat, rep) : txt.split(pattern).join(rep);
      }
    });
  }
}"#,
        pt,
    ));

    // 19. trusted-click-element (TRUSTED)
    resources.push(res_js(
        "trusted-click-element.js",
        &["trusted-click-element"],
        r#"function yueTrustedClick(selectors, extraMatch, delayMs) {
  if (!selectors) return;
  var d = parseInt(delayMs, 10) || 250;
  function tryClick() {
    if (extraMatch && location.href.indexOf(extraMatch) === -1) return false;
    var els = document.querySelectorAll(selectors);
    if (!els || !els.length) return false;
    for (var i = 0; i < els.length; i++) {
      try { els[i].click(); } catch(_) {}
    }
    return true;
  }
  setTimeout(function() {
    if (tryClick()) return;
    var mo = new MutationObserver(function() {
      if (tryClick()) mo.disconnect();
    });
    if (document.documentElement) mo.observe(document.documentElement, { childList: true, subtree: true });
    setTimeout(function(){ mo.disconnect(); }, 10000);
  }, d);
}"#,
        pt,
    ));

    // 20. trusted-prevent-dom-bypass (TRUSTED)
    resources.push(res_js(
        "trusted-prevent-dom-bypass.js",
        &["trusted-prevent-dom-bypass"],
        r#"function yuePreventDomBypass(targetMethod, propToWrap) {
  if (!targetMethod || !propToWrap) return;
  var parts = targetMethod.split('.');
  var hostObj = window;
  for (var i = 0; i < parts.length - 1 && hostObj; i++) hostObj = hostObj[parts[i]];
  var mName = parts[parts.length - 1];
  if (!hostObj || typeof hostObj[mName] !== 'function') return;
  var orig = hostObj[mName];
  hostObj[mName] = function(node) {
    var r = orig.apply(this, arguments);
    try {
      if (node && node.tagName === 'IFRAME' && node.contentWindow) {
        node.contentWindow[propToWrap] = window[propToWrap];
      }
    } catch(_) {}
    return r;
  };
}"#,
        pt,
    ));

    // 21. remove-node-text / rmnt
    resources.push(res_js(
        "remove-node-text.js",
        &["rmnt.js", "remove-node-text", "rmnt"],
        r#"function yueRmnt(nodeSelector, needle) {
  if (!nodeSelector || !needle) return;
  var re = null;
  try {
    re = needle.charAt(0) === '/' && needle.lastIndexOf('/') > 0
      ? new RegExp(needle.slice(1, needle.lastIndexOf('/')), needle.slice(needle.lastIndexOf('/') + 1))
      : new RegExp(needle.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
  } catch(_) { return; }
  function sweep(root) {
    if (!root || !root.querySelectorAll) return;
    var els = root.querySelectorAll(nodeSelector);
    for (var i = 0; i < els.length; i++) {
      if (re.test(els[i].textContent || '')) {
        try { els[i].textContent = ''; els[i].remove(); } catch(_) {}
      }
    }
  }
  var mo = new MutationObserver(function(muts) {
    for (var i = 0; i < muts.length; i++) {
      var nodes = muts[i].addedNodes;
      for (var j = 0; j < nodes.length; j++) {
        var n = nodes[j];
        if (n.nodeType === 1) {
          if (n.matches && n.matches(nodeSelector) && re.test(n.textContent || '')) {
            n.textContent = ''; n.remove();
          } else {
            sweep(n);
          }
        }
      }
    }
  });
  if (document.documentElement) {
    sweep(document.documentElement);
    mo.observe(document.documentElement, { childList: true, subtree: true });
  }
}"#,
        p0,
    ));

    // 22. trusted-replace-node-text / rpnt (TRUSTED)
    resources.push(res_js(
        "trusted-replace-node-text.js",
        &["rpnt.js", "trusted-rpnt.js", "trusted-replace-node-text", "rpnt", "trusted-rpnt"],
        r#"function yueRpnt(nodeSelector, pattern, replacement) {
  if (!nodeSelector || !pattern) return;
  var re = null, isRe = false;
  if (pattern.charAt(0) === '/' && pattern.lastIndexOf('/') > 0) {
    var li = pattern.lastIndexOf('/');
    try { re = new RegExp(pattern.slice(1, li), pattern.slice(li + 1) || 'g'); isRe = true; } catch(_) {}
  }
  var rep = replacement === undefined ? '' : replacement;
  function patchEl(el) {
    var t = el.textContent || '';
    var next = isRe ? t.replace(re, rep) : t.split(pattern).join(rep);
    if (next !== t) el.textContent = next;
  }
  var mo = new MutationObserver(function(muts) {
    for (var i = 0; i < muts.length; i++) {
      var nodes = muts[i].addedNodes;
      for (var j = 0; j < nodes.length; j++) {
        var n = nodes[j];
        if (n.nodeType === 1 && n.matches && n.matches(nodeSelector)) patchEl(n);
      }
    }
  });
  if (document.documentElement) mo.observe(document.documentElement, { childList: true, subtree: true });
}"#,
        pt,
    ));

    // 23. remove-attr / ra
    resources.push(res_js(
        "remove-attr.js",
        &["ra.js", "remove-attr", "ra"],
        r#"function yueRemoveAttr(attrs, selector) {
  if (!attrs) return;
  var list = attrs.split('|');
  var sel = selector || ('[' + list.join('],[') + ']');
  function run() {
    var els = document.querySelectorAll(sel);
    for (var i = 0; i < els.length; i++) {
      for (var j = 0; j < list.length; j++) els[i].removeAttribute(list[j]);
    }
  }
  run();
  if (document.documentElement) {
    new MutationObserver(run).observe(document.documentElement, { childList: true, subtree: true, attributes: true });
  }
}"#,
        p0,
    ));

    // 24. remove-class / rc
    resources.push(res_js(
        "remove-class.js",
        &["rc.js", "remove-class", "rc"],
        r#"function yueRemoveClass(classes, selector) {
  if (!classes) return;
  var list = classes.split('|');
  var sel = selector || ('.' + list.join(',.'));
  function run() {
    var els = document.querySelectorAll(sel);
    for (var i = 0; i < els.length; i++) {
      for (var j = 0; j < list.length; j++) els[i].classList.remove(list[j]);
    }
  }
  run();
  if (document.documentElement) {
    new MutationObserver(run).observe(document.documentElement, { childList: true, subtree: true });
  }
}"#,
        p0,
    ));

    // 25. set-cookie & cookie-remover
    resources.push(res_js(
        "set-cookie.js",
        &["set-cookie", "trusted-set-cookie.js", "trusted-set-cookie"],
        r#"function yueSetCookie(name, value, path) {
  if (!name) return;
  try {
    document.cookie = name + '=' + (value || '') + '; path=' + (path || '/') + '; max-age=31536000; SameSite=Lax';
  } catch(_) {}
}"#,
        p0,
    ));

    resources.push(res_js(
        "cookie-remover.js",
        &["cookie-remover"],
        r#"function yueCookieRemover(needle) {
  if (!needle) return;
  var parts = (document.cookie || '').split(';');
  for (var i = 0; i < parts.length; i++) {
    var cname = parts[i].split('=')[0].trim();
    if (cname && cname.indexOf(needle) !== -1) {
      document.cookie = cname + '=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
    }
  }
}"#,
        p0,
    ));

    // 26. trusted-set-local-storage-item & trusted-set-session-storage-item (TRUSTED)
    resources.push(res_js(
        "trusted-set-local-storage-item.js",
        &["trusted-set-local-storage-item"],
        r#"function yueSetLocalStorage(k, v) {
  if (!k) return;
  try { localStorage.setItem(k, v === undefined ? '' : v); } catch(_) {}
}"#,
        pt,
    ));

    resources.push(res_js(
        "trusted-set-session-storage-item.js",
        &["trusted-set-session-storage-item"],
        r#"function yueSetSessionStorage(k, v) {
  if (!k) return;
  try { sessionStorage.setItem(k, v === undefined ? '' : v); } catch(_) {}
}"#,
        pt,
    ));

    // 27. Anti-adblock / PopAds / WebRTC / eval shields
    resources.push(res_js(
        "noeval.js",
        &["noeval", "noeval-if.js", "noeval-if"],
        r#"function yueNoeval(needle) {
  var orig = window.eval;
  window.eval = function(s) {
    if (!needle || String(s || '').indexOf(needle) !== -1) return undefined;
    return orig.apply(this, arguments);
  };
}"#,
        p0,
    ));

    resources.push(res_js(
        "nowebrtc.js",
        &["nowebrtc"],
        r#"function yueNowebrtc() {
  var noop = function(){ return undefined; };
  try { window.RTCPeerConnection = noop; window.webkitRTCPeerConnection = noop; } catch(_) {}
}"#,
        p0,
    ));

    resources.push(res_js(
        "nofab.js",
        &["nofab", "nobab.js", "nobab", "fuckadblock.js-3.2.0"],
        r#"function yueNofab() {
  var noop = function(){};
  var fake = { on: function(){ return this; }, onDetected: function(){ return this; }, onNotDetected: function(cb){ if (cb) setTimeout(cb, 1); return this; }, setOption: function(){ return this; }, check: noop };
  try { window.FuckAdBlock = function(){ return fake; }; window.BlockAdBlock = function(){ return fake; }; window.fuckAdBlock = fake; window.blockAdBlock = fake; } catch(_) {}
}"#,
        p0,
    ));

    resources.push(res_js(
        "popads-dummy.js",
        &["popads-dummy", "popads.net.js", "popads.net"],
        r#"function yuePopadsDummy() {
  try {
    Object.defineProperty(window, 'PopAds', { configurable: false, get: function(){ return undefined; }, set: function(){} });
    Object.defineProperty(window, 'popns', { configurable: false, get: function(){ return undefined; }, set: function(){} });
  } catch(_) {}
}"#,
        p0,
    ));

    // 28. Brave video background play helper
    resources.push(res_js(
        "brave-video-bg-play.js",
        &["brave-video-bg-play"],
        r#"function yueBraveBgPlay() {
  try {
    Object.defineProperty(document, 'hidden', { configurable: true, get: function(){ return false; } });
    Object.defineProperty(document, 'visibilityState', { configurable: true, get: function(){ return 'visible'; } });
    window.addEventListener('visibilitychange', function(e){ e.stopImmediatePropagation(); }, true);
  } catch(_) {}
}"#,
        p0,
    ));

    engine.use_resources(resources);
}
