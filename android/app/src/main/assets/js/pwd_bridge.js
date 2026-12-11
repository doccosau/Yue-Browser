(function () {
  if (window.__yuePwdHooked || window.top !== window.self) return;
  window.__yuePwdHooked = true;

  var USER_STORE_KEY = '__yue_last_user';
  var lastSentKey = '';
  var lastAutoFilledPwd = '';
  var lastAutoFillAtMs = 0;
  var lastFocusEmitMs = 0;
  var userInteractedPwd = false;

  function postPwd(obj) {
    try {
      if (window.__yueChannel && typeof window.__yueChannel.postMessage === 'function') {
        window.__yueChannel.postMessage(JSON.stringify(obj));
      }
    } catch (_) {}
  }

  function rememberUser(val) {
    var u = (val || '').trim();
    if (!u || u.length > 128) return;
    try {
      sessionStorage.setItem(USER_STORE_KEY, JSON.stringify({ u: u, ts: Date.now() }));
    } catch (_) {}
  }

  function recallUser() {
    try {
      var raw = sessionStorage.getItem(USER_STORE_KEY);
      if (!raw) return '';
      var obj = JSON.parse(raw);
      if (obj && obj.u && (Date.now() - (obj.ts || 0)) < 600000) return String(obj.u);
    } catch (_) {}
    return '';
  }

  function isLikelyUserField(el) {
    if (!el || el.tagName !== 'INPUT') return false;
    var t = (el.type || 'text').toLowerCase();
    if (t === 'password' || t === 'hidden' || t === 'checkbox' || t === 'radio' ||
        t === 'submit' || t === 'button' || t === 'file' || t === 'search') return false;
    var name = ((el.name || '') + ' ' + (el.id || '') + ' ' + (el.getAttribute('aria-label') || '')).toLowerCase();
    if (name.indexOf('search') !== -1 || name === 'q' || el.getAttribute('role') === 'searchbox') return false;
    return t === 'email' || t === 'text' || t === 'tel' || t === 'username' || t === '';
  }

  function isVisible(el) {
    try {
      return !!(el && (el.offsetParent !== null || el.getClientRects().length > 0));
    } catch (_) {
      return false;
    }
  }

  function findPwdField(scope) {
    var pwds = scope.querySelectorAll('input[type="password"]');
    var pwd = null;
    for (var p = 0; p < pwds.length; p++) {
      if (pwds[p].value && pwds[p].value.length >= 2) {
        pwd = pwds[p];
        if (isVisible(pwd)) break;
      }
    }
    return pwd;
  }

  function findFormCreds(root) {
    var scope = (root && root.querySelectorAll) ? root : document;
    var pwd = findPwdField(scope);
    if (!pwd && scope !== document) return findFormCreds(document);
    if (!pwd || !pwd.value || pwd.value.length < 2) return null;

    var allInputs = Array.prototype.slice.call(scope.querySelectorAll('input'));
    var pwdIdx = allInputs.indexOf(pwd);
    var userVal = '';
    for (var i = allInputs.length - 1; i >= 0; i--) {
      if (pwdIdx >= 0 && i > pwdIdx) continue;
      var c = allInputs[i];
      if (isLikelyUserField(c) && isVisible(c) && c.value && c.value.trim().length > 0 && c.value.length <= 128) {
        userVal = c.value.trim();
        break;
      }
    }
    if (!userVal) {
      for (var j = 0; j < allInputs.length; j++) {
        var f = allInputs[j];
        if (isLikelyUserField(f) && f.value && f.value.trim().length > 0 && f.value.length <= 128) {
          userVal = f.value.trim();
          break;
        }
      }
    }
    if (!userVal) userVal = recallUser();
    if (!userVal) return null;
    return { username: userVal, password: pwd.value, pwdEl: pwd };
  }

  function emitCreds(scope, requireUserInteraction) {
    if (location.protocol !== 'https:') return;
    var creds = findFormCreds(scope || document);
    if (!creds) return;
    var filledByExternal = !!(creds.pwdEl && creds.pwdEl.value && creds.pwdEl.defaultValue !== creds.pwdEl.value);
    if (requireUserInteraction && !userInteractedPwd && !filledByExternal) return;
    if (lastAutoFilledPwd && creds.password === lastAutoFilledPwd) return;
    var key = creds.username + '\n' + creds.password;
    if (key === lastSentKey) return;
    lastSentKey = key;
    postPwd({
      type: 'CREDENTIAL_SUBMIT',
      host: location.hostname,
      username: creds.username,
      password: creds.password
    });
  }

  document.addEventListener('input', function (ev) {
    var t = ev.target;
    if (!t || t.tagName !== 'INPUT') return;
    var type = (t.type || 'text').toLowerCase();
    if (type === 'password') {
      if (t.value && t.value.length >= 2 && t.value !== lastAutoFilledPwd) {
        userInteractedPwd = true;
      }
    } else if (isLikelyUserField(t) && t.value) {
      rememberUser(t.value);
    }
  }, true);

  document.addEventListener('change', function (ev) {
    var t = ev.target;
    if (!t || t.tagName !== 'INPUT') return;
    var type = (t.type || 'text').toLowerCase();
    if (type === 'password') {
      if (t.value && t.value.length >= 2 && t.value !== lastAutoFilledPwd) {
        userInteractedPwd = true;
      }
    } else if (isLikelyUserField(t) && t.value) {
      rememberUser(t.value);
    }
  }, true);

  document.addEventListener('focusin', function (ev) {
    if (location.protocol !== 'https:') return;
    var t = ev.target;
    if (!t || t.tagName !== 'INPUT') return;
    var now = Date.now();
    if ((now - lastAutoFillAtMs) < 1200 || (now - lastFocusEmitMs) < 1600) return;
    var type = (t.type || 'text').toLowerCase();
    var hasPwd = !!document.querySelector('input[type="password"]');
    var ac = (t.getAttribute('autocomplete') || '').toLowerCase();
    var loginLikeUser = isLikelyUserField(t) &&
      (hasPwd || type === 'email' || ac.indexOf('user') !== -1 || ac.indexOf('email') !== -1);
    if (type === 'password' || loginLikeUser) {
      lastFocusEmitMs = now;
      postPwd({
        type: 'AUTOFILL_FOCUS',
        host: location.hostname,
        hasPwd: hasPwd
      });
    }
  }, true);

  document.addEventListener('submit', function (ev) {
    var form = ev.target && ev.target.querySelector ? ev.target : document;
    emitCreds(form, false);
  }, true);

  document.addEventListener('click', function (ev) {
    var btn = ev.target && ev.target.closest ? ev.target.closest('button, input[type="submit"], input[type="button"], [role="button"]') : null;
    if (!btn) return;
    var form = btn.closest ? (btn.closest('form') || document) : document;
    setTimeout(function () { emitCreds(form, true); }, 20);
  }, true);

  document.addEventListener('keydown', function (ev) {
    if (ev.key === 'Enter' && ev.target && ev.target.tagName === 'INPUT') {
      var form = ev.target.closest ? (ev.target.closest('form') || document) : document;
      setTimeout(function () { emitCreds(form, true); }, 20);
    }
  }, true);

  window.addEventListener('pagehide', function () {
    emitCreds(document, true);
  }, true);

  function setNativeVal(el, val) {
    try {
      var proto = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value');
      if (proto && proto.set) proto.set.call(el, val);
      else el.value = val;
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
    } catch (_) {}
  }

  window.__yueFillLogin = function (username, password) {
    var pwds = document.querySelectorAll('input[type="password"]');
    var pwd = null;
    for (var p = 0; p < pwds.length; p++) {
      if (isVisible(pwds[p])) {
        pwd = pwds[p];
        break;
      }
    }
    if (!pwd && pwds.length > 0) pwd = pwds[0];

    var allInputs = Array.prototype.slice.call(document.querySelectorAll('input'));
    var pwdIdx = pwd ? allInputs.indexOf(pwd) : -1;
    var filledUser = false;

    for (var i = (pwdIdx >= 0 ? pwdIdx - 1 : allInputs.length - 1); i >= 0; i--) {
      var c = allInputs[i];
      if (isLikelyUserField(c) && isVisible(c)) {
        setNativeVal(c, username);
        rememberUser(username);
        filledUser = true;
        break;
      }
    }
    if (!filledUser && pwdIdx >= 0) {
      for (var j = 0; j < allInputs.length; j++) {
        var f = allInputs[j];
        if (isLikelyUserField(f) && isVisible(f)) {
          setNativeVal(f, username);
          rememberUser(username);
          filledUser = true;
          break;
        }
      }
    }
    if (pwd) {
      lastAutoFilledPwd = password || '';
      lastAutoFillAtMs = Date.now();
      userInteractedPwd = false;
      setNativeVal(pwd, password);
      return true;
    }
    if (filledUser) {
      lastAutoFillAtMs = Date.now();
    }
    return filledUser;
  };
})();
