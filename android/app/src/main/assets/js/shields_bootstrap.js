(function () {
  'use strict';
  if (window.__yueBootstrapInstalled) return;
  window.__yueBootstrapInstalled = true;
  if (!window.__yueConsoleHooked) {
    window.__yueConsoleHooked = true;
    window.__yueLogs = window.__yueLogs || [];
    var __yueFmt = function (a) {
      if (a instanceof Error) return a.stack ? String(a.stack) : ((a.name || 'Error') + ': ' + (a.message || ''));
      if (typeof a === 'object' && a !== null) {
        try { return JSON.stringify(a); } catch (_) { return String(a); }
      }
      return String(a);
    };
    var __yuePush = function (level, args) {
      try {
        var msg = [];
        for (var i = 0; i < args.length; i++) msg.push(__yueFmt(args[i]));
        window.__yueLogs.push({ l: level, m: msg.join(' ').slice(0, 600) });
        if (window.__yueLogs.length > 200) window.__yueLogs.shift();
        if (window.__yueRenderLogs) window.__yueRenderLogs();
      } catch (_) {}
    };
    ['log', 'info', 'debug', 'warn', 'error'].forEach(function (lvl) {
      var orig = console[lvl];
      console[lvl] = function () {
        __yuePush(lvl, arguments);
        if (orig) return orig.apply(console, arguments);
      };
    });
    window.addEventListener('error', function (e) {
      if (e && e.error instanceof Error) __yuePush('error', [e.error]);
      else if (e && e.message) __yuePush('error', [e.message + ' (' + (e.lineno || 0) + ')']);
      else if (e && e.target) __yuePush('error', ['Resource load failed: ' + (e.target.src || e.target.href || e.target.tagName || 'resource')]);
    }, true);
    window.addEventListener('unhandledrejection', function (e) {
      __yuePush('error', ['Promise: ' + __yueFmt(e ? e.reason : '')]);
    });
  }
  if (location.protocol !== 'http:' && location.protocol !== 'https:') return;
  if (!location.origin || location.origin === 'null') return;

  function toRegexOrNeedle(arg) {
    if (!arg) return { re: null, needle: '' };
    if (arg.charAt(0) === '/' && arg.lastIndexOf('/') > 0) {
      var li = arg.lastIndexOf('/');
      try {
        return { re: new RegExp(arg.slice(1, li), arg.slice(li + 1)), needle: '' };
      } catch (_) {}
    }
    return { re: null, needle: arg };
  }

  function testMatcher(m, str) {
    if (m.re) return m.re.test(str);
    return str.indexOf(m.needle) !== -1;
  }

  function applyProceduralFilters(procList) {
    if (!procList || !procList.length) return;
    var scheduled = false;

    function matchSingleOp(els, op) {
      var out = [];
      var t = op.type;
      var arg = op.arg || '';
      if (t === 'css-selector') {
        if (!els) {
          try { return Array.prototype.slice.call(document.querySelectorAll(arg)); } catch (_) { return []; }
        }
        for (var i = 0; i < els.length; i++) {
          try { if (els[i].matches && els[i].matches(arg)) out.push(els[i]); } catch (_) {}
        }
        return out;
      }
      var list = els || Array.prototype.slice.call(document.querySelectorAll('*'));
      if (t === 'has-text') {
        var m = toRegexOrNeedle(arg);
        for (var j = 0; j < list.length; j++) {
          if (testMatcher(m, list[j].textContent || '')) out.push(list[j]);
        }
      } else if (t === 'min-text-length') {
        var minLen = parseInt(arg, 10) || 0;
        for (var k = 0; k < list.length; k++) {
          if ((list[k].textContent || '').trim().length >= minLen) out.push(list[k]);
        }
      } else if (t === 'upward') {
        var steps = /^\d+$/.test(arg) ? parseInt(arg, 10) : 0;
        for (var u = 0; u < list.length; u++) {
          var el = list[u];
          if (steps > 0) {
            for (var s = 0; s < steps && el; s++) el = el.parentElement;
          } else if (arg) {
            try { el = el.closest ? el.closest(arg) : null; } catch (_) { el = null; }
          }
          if (el && out.indexOf(el) === -1) out.push(el);
        }
      } else if (t === 'matches-attr') {
        var eqIdx = arg.indexOf('=');
        var attrName = eqIdx >= 0 ? arg.slice(0, eqIdx).trim() : arg.trim();
        var attrVal = eqIdx >= 0 ? arg.slice(eqIdx + 1).trim() : null;
        var am = attrVal !== null ? toRegexOrNeedle(attrVal) : null;
        for (var a = 0; a < list.length; a++) {
          if (list[a].hasAttribute && list[a].hasAttribute(attrName)) {
            if (!am || testMatcher(am, list[a].getAttribute(attrName) || '')) out.push(list[a]);
          }
        }
      } else if (t === 'matches-path') {
        var pm = toRegexOrNeedle(arg);
        if (testMatcher(pm, location.pathname + location.search)) return list;
        return [];
      } else if (t === 'matches-css' || t === 'matches-css-before' || t === 'matches-css-after') {
        var pseudo = t === 'matches-css-before' ? '::before' : (t === 'matches-css-after' ? '::after' : null);
        var colon = arg.indexOf(':');
        if (colon > 0) {
          var cssProp = arg.slice(0, colon).trim();
          var cssM = toRegexOrNeedle(arg.slice(colon + 1).trim());
          for (var c = 0; c < list.length; c++) {
            try {
              var cs = getComputedStyle(list[c], pseudo);
              if (cs && testMatcher(cssM, cs.getPropertyValue(cssProp) || '')) out.push(list[c]);
            } catch (_) {}
          }
        }
      } else if (t === 'xpath') {
        for (var x = 0; x < (els ? els.length : 1); x++) {
          try {
            var ctxNode = els ? els[x] : document;
            var xr = document.evaluate(arg, ctxNode, null, XPathResult.ORDERED_NODE_SNAPSHOT_TYPE, null);
            for (var xi = 0; xi < xr.snapshotLength; xi++) {
              var xn = xr.snapshotItem(xi);
              if (xn && xn.nodeType === 1 && out.indexOf(xn) === -1) out.push(xn);
            }
          } catch (_) {}
        }
      } else {
        return [];
      }
      return out;
    }

    function applyAction(el, action) {
      if (!el || !el.isConnected) return;
      if (!action) {
        if (el.getAttribute('data-yue-hidden') !== '1') {
          el.setAttribute('data-yue-hidden', '1');
          el.style.setProperty('display', 'none', 'important');
          el.style.setProperty('visibility', 'hidden', 'important');
        }
        return;
      }
      var at = action.type;
      var aa = action.arg || '';
      if (at === 'remove') {
        try { el.remove(); } catch (_) {}
      } else if (at === 'style' && aa) {
        if (el.getAttribute('data-yue-styled') !== aa) {
          el.setAttribute('data-yue-styled', aa);
          el.style.cssText += ';' + aa;
        }
      } else if (at === 'remove-attr' && aa) {
        if (el.hasAttribute(aa)) el.removeAttribute(aa);
      } else if (at === 'remove-class' && aa) {
        if (el.classList) el.classList.remove(aa);
      }
    }

    function runPass() {
      scheduled = false;
      for (var i = 0; i < procList.length; i++) {
        var rule = procList[i];
        var ops = rule && rule.selector;
        if (!ops || !ops.length) continue;
        var matched = null;
        for (var s = 0; s < ops.length; s++) {
          matched = matchSingleOp(matched, ops[s]);
          if (!matched || !matched.length) break;
        }
        if (matched && matched.length) {
          for (var m = 0; m < matched.length; m++) {
            applyAction(matched[m], rule.action);
          }
        }
      }
    }

    function schedule() {
      if (scheduled) return;
      scheduled = true;
      requestAnimationFrame(runPass);
    }

    if (document.readyState === 'loading') {
      document.addEventListener('DOMContentLoaded', runPass, { once: true });
    } else {
      runPass();
    }
    if (document.documentElement) {
      new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
    } else {
      document.addEventListener('DOMContentLoaded', function () {
        if (document.documentElement) {
          new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
        }
      }, { once: true });
    }
  }

  function applyCosmeticBundle(bundle) {
    if (!bundle) return;
    if (bundle.desktop) {
      installDesktopEnvironment();
    }
    if (bundle.css) {
      var injectCss = function () {
        if (document.getElementById('__yue_cosmetic_css')) return;
        var st = document.createElement('style');
        st.id = '__yue_cosmetic_css';
        st.textContent = bundle.css;
        (document.head || document.documentElement).appendChild(st);
      };
      if (document.head || document.documentElement) injectCss();
      else document.addEventListener('DOMContentLoaded', injectCss, { once: true });
    }
    if (bundle.js) {
      try { (0, eval)(bundle.js); } catch (_) {}
    }
    if (bundle.proc && bundle.proc.length) {
      applyProceduralFilters(bundle.proc);
    }
    window.__yueShieldsRanAtStart = true;
  }

  function installDesktopEnvironment() {
    if (window.__yueDesktopApplied) return;
    window.__yueDesktopApplied = true;
    try {
      var fakeUaData = {
        brands: [
          { brand: 'Chromium', version: '136' },
          { brand: 'Google Chrome', version: '136' },
          { brand: 'Not.A/Brand', version: '99' }
        ],
        mobile: false,
        platform: 'Windows',
        getHighEntropyValues: function () {
          return Promise.resolve({
            brands: fakeUaData.brands,
            mobile: false,
            platform: 'Windows',
            platformVersion: '15.0.0',
            architecture: 'x86',
            bitness: '64',
            model: '',
            uaFullVersion: '136.0.0.0'
          });
        },
        toJSON: function () { return { brands: fakeUaData.brands, mobile: false, platform: 'Windows' }; }
      };
      Object.defineProperty(navigator, 'userAgentData', { configurable: true, get: function () { return fakeUaData; } });
      Object.defineProperty(navigator, 'platform', { configurable: true, get: function () { return 'Win32'; } });
      Object.defineProperty(navigator, 'maxTouchPoints', { configurable: true, get: function () { return 0; } });
    } catch (_) {}

    function enforceDesktopViewport() {
      var head = document.head || document.documentElement;
      if (!head) return;
      var metas = document.querySelectorAll('meta[name="viewport"]');
      var updated = false;
      for (var i = 0; i < metas.length; i++) {
        var c = metas[i].getAttribute('content') || '';
        if (c.indexOf('width=1120') === -1) {
          metas[i].setAttribute('content', 'width=1120');
        }
        updated = true;
      }
      if (!updated) {
        var m = document.createElement('meta');
        m.name = 'viewport';
        m.content = 'width=1120';
        head.appendChild(m);
      }
    }

    if (document.documentElement) {
      enforceDesktopViewport();
      new MutationObserver(enforceDesktopViewport).observe(document.documentElement, {
        childList: true, subtree: true, attributes: true, attributeFilter: ['content']
      });
    } else {
      document.addEventListener('DOMContentLoaded', enforceDesktopViewport, { once: true });
    }
  }

  window.__yueApplyBundle = applyCosmeticBundle;

  function applyBundleAndSyncFlags(b) {
    if (!b || typeof b !== 'object') return;
    if (typeof b.bgPlay === 'boolean') {
      window.__yueInitBgPlay = b.bgPlay;
      if (window.__yueControl) {
        try { window.__yueControl('SET_BG', b.bgPlay); } catch (_) {}
      }
    }
    if (b.shieldsActive === false) {
      window.__yueShieldsDisabled = true;
    } else if (b.shieldsActive === true) {
      window.__yueShieldsDisabled = false;
    }
    applyCosmeticBundle(b);
  }

  window.__yueApplyBundle = applyBundleAndSyncFlags;

  // Synchronous same-origin bundle fetch at document-start (< 0.3ms in local WebView IO thread!)
  try {
    var xhr = new XMLHttpRequest();
    xhr.open('GET', '/__yue_shields_init__?u=' + encodeURIComponent(location.href), false);
    xhr.send(null);
    if (xhr.status === 200 && xhr.responseText && xhr.responseText.charAt(0) === '{') {
      applyBundleAndSyncFlags(JSON.parse(xhr.responseText));
    }
  } catch (_) {}
})();
