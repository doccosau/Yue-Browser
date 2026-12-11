(function () {
  var existing = document.getElementById('__yue_console_panel');
  if (existing) {
    existing.remove();
    return;
  }

  if (!window.__yueConsoleHooked) {
    window.__yueConsoleHooked = true;
    window.__yueLogs = window.__yueLogs || [];
    function formatArg(a) {
      if (a instanceof Error) return a.stack ? String(a.stack) : ((a.name || 'Error') + ': ' + (a.message || ''));
      if (typeof a === 'object' && a !== null) {
        try { return JSON.stringify(a); } catch (_) { return String(a); }
      }
      return String(a);
    }
    function pushLog(level, args) {
      try {
        var msg = [];
        for (var i = 0; i < args.length; i++) {
          msg.push(formatArg(args[i]));
        }
        window.__yueLogs.push({ l: level, m: msg.join(' ').slice(0, 600) });
        if (window.__yueLogs.length > 200) window.__yueLogs.shift();
        if (window.__yueRenderLogs) window.__yueRenderLogs();
      } catch (_) {}
    }
    ['log', 'info', 'debug', 'warn', 'error'].forEach(function (lvl) {
      var orig = console[lvl];
      console[lvl] = function () {
        pushLog(lvl, arguments);
        if (orig) return orig.apply(console, arguments);
      };
    });
    window.addEventListener('error', function (e) {
      if (e && e.message) {
        pushLog('error', [e.message + ' (' + (e.lineno || 0) + ')']);
      } else if (e && e.target) {
        var src = e.target.src || e.target.href || e.target.tagName || 'resource';
        pushLog('error', ['Resource load failed: ' + src]);
      }
    }, true);
    window.addEventListener('unhandledrejection', function (e) {
      var r = e ? e.reason : '';
      pushLog('error', ['Promise: ' + formatArg(r)]);
    });
  }

  var panel = document.createElement('div');
  panel.id = '__yue_console_panel';
  panel.style.cssText = 'position:fixed;left:8px;right:8px;bottom:14px;height:36vh;max-height:300px;z-index:2147483647;background:rgba(16,18,22,0.95);color:#E6EDF3;border:1px solid #30363D;border-radius:12px;display:flex;flex-direction:column;font-family:monospace;font-size:12px;box-shadow:0 8px 24px rgba(0,0,0,0.45);';

  var header = document.createElement('div');
  header.style.cssText = 'display:flex;align-items:center;padding:6px 10px;border-bottom:1px solid #30363D;gap:8px;';
  var title = document.createElement('span');
  title.textContent = 'Web Inspector';
  title.style.cssText = 'flex:1;font-weight:bold;color:#7FB3D5;';
  function mkBtn(txt, fn) {
    var b = document.createElement('button');
    b.type = 'button';
    b.textContent = txt;
    b.style.cssText = 'background:#21262D;color:#E6EDF3;border:1px solid #30363D;border-radius:6px;padding:3px 8px;font-size:11px;';
    b.onclick = fn;
    return b;
  }
  header.appendChild(title);
  header.appendChild(mkBtn('Clear', function () {
    window.__yueLogs = [];
    render();
  }));
  var cleanupViewport = null;
  function closePanel() {
    window.__yueRenderLogs = null;
    if (cleanupViewport) {
      cleanupViewport();
      cleanupViewport = null;
    }
    panel.remove();
  }
  header.appendChild(mkBtn('Close', closePanel));
  panel.appendChild(header);

  var body = document.createElement('div');
  body.style.cssText = 'flex:1;overflow-y:auto;padding:6px 10px;line-height:1.4;word-break:break-word;';
  panel.appendChild(body);

  function render() {
    if (!panel.isConnected) {
      window.__yueRenderLogs = null;
      return;
    }
    while (body.firstChild) body.removeChild(body.firstChild);
    var logs = window.__yueLogs || [];
    for (var i = 0; i < logs.length; i++) {
      var row = document.createElement('div');
      row.style.cssText = 'padding:2px 0;border-bottom:1px solid rgba(255,255,255,0.06);';
      var l = logs[i].l;
      row.style.color = l === 'error' ? '#FF7B72' : (l === 'warn' ? '#D29922' : '#E6EDF3');
      row.textContent = '[' + l + '] ' + logs[i].m;
      body.appendChild(row);
    }
    body.scrollTop = body.scrollHeight;
  }
  window.__yueRenderLogs = render;
  render();

  var foot = document.createElement('div');
  foot.style.cssText = 'display:flex;padding:6px 8px;border-top:1px solid #30363D;gap:6px;';
  var inp = document.createElement('input');
  inp.type = 'text';
  inp.placeholder = '> expression';
  inp.style.cssText = 'flex:1;background:#0D1117;color:#E6EDF3;border:1px solid #30363D;border-radius:6px;padding:5px 8px;font-family:monospace;font-size:12px;';
  function runExpr() {
    var code = inp.value.trim();
    if (!code) return;
    inp.value = '';
    console.log('> ' + code);
    try {
      var res = (0, eval)(code);
      console.log('<', res);
    } catch (e) {
      console.error(e && e.message ? e.message : String(e));
    }
  }
  inp.addEventListener('keydown', function (ev) {
    if (ev.key === 'Enter') runExpr();
  });
  foot.appendChild(inp);
  foot.appendChild(mkBtn('Run', runExpr));
  panel.appendChild(foot);
  if (window.visualViewport) {
    var updateImeOffset = function () {
      if (!panel.isConnected) return;
      var vv = window.visualViewport;
      var kbHeight = Math.max(0, Math.round(window.innerHeight - vv.height - vv.offsetTop));
      panel.style.bottom = (14 + kbHeight) + 'px';
    };
    window.visualViewport.addEventListener('resize', updateImeOffset);
    window.visualViewport.addEventListener('scroll', updateImeOffset);
    cleanupViewport = function () {
      window.visualViewport.removeEventListener('resize', updateImeOffset);
      window.visualViewport.removeEventListener('scroll', updateImeOffset);
    };
    updateImeOffset();
  }
  (document.body || document.documentElement).appendChild(panel);
})();
