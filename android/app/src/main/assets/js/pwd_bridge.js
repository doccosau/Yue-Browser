(function () {
  if (window.__yuePwdHooked || window.top !== window.self) return;
  window.__yuePwdHooked = true;

  function postPwd(obj) {
    try {
      if (window.__yueChannel && typeof window.__yueChannel.postMessage === 'function') {
        window.__yueChannel.postMessage(JSON.stringify(obj));
      }
    } catch (_) {}
  }

  function findFormCreds(root) {
    var pwd = root.querySelector('input[type="password"]');
    if (!pwd || !pwd.value || pwd.value.length < 2) return null;
    var candidates = root.querySelectorAll('input[type="email"], input[type="text"], input[type="tel"], input:not([type])');
    var userVal = '';
    for (var i = 0; i < candidates.length; i++) {
      var c = candidates[i];
      if (c.offsetParent !== null && c.value && c.value.trim().length > 0 && c.value.length <= 128) {
        userVal = c.value.trim();
        break;
      }
    }
    if (!userVal) return null;
    return { username: userVal, password: pwd.value };
  }

  document.addEventListener('submit', function (ev) {
    var form = ev.target && ev.target.querySelector ? ev.target : document;
    var creds = findFormCreds(form) || findFormCreds(document);
    if (creds && location.protocol === 'https:') {
      postPwd({
        type: 'CREDENTIAL_SUBMIT',
        host: location.hostname,
        username: creds.username,
        password: creds.password
      });
    }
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
    var pwd = document.querySelector('input[type="password"]');
    if (!pwd) return false;
    var candidates = document.querySelectorAll('input[type="email"], input[type="text"], input[type="tel"], input:not([type])');
    for (var i = 0; i < candidates.length; i++) {
      var c = candidates[i];
      if (c.offsetParent !== null) {
        setNativeVal(c, username);
        break;
      }
    }
    setNativeVal(pwd, password);
    return true;
  };
})();
