(function () {
  'use strict';
  if (window.__yueXhrBridgeInstalled) return;
  if (location.protocol !== 'http:' && location.protocol !== 'https:') return;
  // Native replies always land in the top document, so the bridge only serves the main frame.
  if (window !== window.top) return;
  if (!window.__yueXhrChannel || typeof window.__yueXhrChannel.postMessage !== 'function') return;
  window.__yueXhrBridgeInstalled = true;

  var OrigXHR = window.XMLHttpRequest;
  if (!OrigXHR || !OrigXHR.prototype) return;

  var origOpen = OrigXHR.prototype.open;
  var origSetHeader = OrigXHR.prototype.setRequestHeader;
  var origSend = OrigXHR.prototype.send;
  var origAbort = OrigXHR.prototype.abort;

  var nextId = 1;
  var pending = Object.create(null);

  function resolveUrl(raw) {
    try { return new URL(raw, location.href); } catch (_) { return null; }
  }

  function isSameOriginTextEligible(xhr) {
    var st = xhr.__yueState;
    if (!st || !st.async || st.aborted) return false;
    var rt = xhr.responseType;
    if (rt && rt !== 'text' && rt !== 'json') return false;
    var u = resolveUrl(st.url);
    if (!u || (u.protocol !== 'http:' && u.protocol !== 'https:')) return false;
    return u.origin === location.origin;
  }

  function emitEvent(xhr, type) {
    try {
      var fn = xhr['on' + type];
      var ev = new Event(type);
      if (typeof fn === 'function') fn.call(xhr, ev);
      xhr.dispatchEvent(ev);
    } catch (_) {}
  }

  function defineRO(xhr, prop, val) {
    try {
      Object.defineProperty(xhr, prop, { value: val, configurable: true, writable: false });
    } catch (_) {}
  }

  window.__yueXhrResolve = function (id, rawJson) {
    var entry = pending[id];
    if (!entry) return;
    delete pending[id];
    var xhr = entry.xhr;
    var st = xhr.__yueState;
    if (!st || st.aborted) return;

    var res;
    try { res = JSON.parse(rawJson); } catch (_) { res = { fallback: true }; }
    if (res && res.networkError) {
      defineRO(xhr, 'readyState', 4);
      defineRO(xhr, 'status', 0);
      emitEvent(xhr, 'readystatechange');
      emitEvent(xhr, 'error');
      emitEvent(xhr, 'loadend');
      return;
    }
    if (!res || res.fallback) {
      // Network/binary/unsupported fallback -> let native WebView handle it as usual
      try {
        origOpen.apply(xhr, st.openArgs);
        for (var k in st.headers) {
          if (Object.prototype.hasOwnProperty.call(st.headers, k)) {
            origSetHeader.call(xhr, k, st.headers[k]);
          }
        }
        origSend.apply(xhr, st.sendArgs);
      } catch (_) {
        defineRO(xhr, 'readyState', 4);
        defineRO(xhr, 'status', 0);
        emitEvent(xhr, 'readystatechange');
        emitEvent(xhr, 'error');
        emitEvent(xhr, 'loadend');
      }
      return;
    }

    st.respHeaders = res.headers || [];
    defineRO(xhr, 'status', res.status || 0);
    defineRO(xhr, 'statusText', res.statusText || '');
    defineRO(xhr, 'responseURL', res.responseURL || st.resolvedUrl);
    defineRO(xhr, 'responseText', res.responseText || '');
    if (xhr.responseType === 'json') {
      var parsed = null;
      try { parsed = JSON.parse(res.responseText || 'null'); } catch (_) {}
      defineRO(xhr, 'response', parsed);
    } else {
      defineRO(xhr, 'response', res.responseText || '');
    }

    defineRO(xhr, 'readyState', 2);
    emitEvent(xhr, 'readystatechange');
    defineRO(xhr, 'readyState', 3);
    emitEvent(xhr, 'readystatechange');
    defineRO(xhr, 'readyState', 4);
    emitEvent(xhr, 'readystatechange');
    emitEvent(xhr, 'load');
    emitEvent(xhr, 'loadend');
  };

  OrigXHR.prototype.open = function (method, url, async) {
    var isAsync = (async === undefined) ? true : !!async;
    var u = resolveUrl(url);
    this.__yueState = {
      method: (method || 'GET').toUpperCase(),
      url: url,
      resolvedUrl: u ? u.href : String(url || ''),
      async: isAsync,
      headers: Object.create(null),
      openArgs: Array.prototype.slice.call(arguments),
      sendArgs: [],
      aborted: false,
      bridged: false,
      respHeaders: []
    };
    return origOpen.apply(this, arguments);
  };

  OrigXHR.prototype.setRequestHeader = function (name, value) {
    if (this.__yueState && name) {
      this.__yueState.headers[String(name)] = String(value);
    }
    return origSetHeader.apply(this, arguments);
  };

  var origGetRespHeader = OrigXHR.prototype.getResponseHeader;
  var origGetAllRespHeaders = OrigXHR.prototype.getAllResponseHeaders;

  OrigXHR.prototype.getResponseHeader = function (name) {
    var st = this.__yueState;
    if (st && st.bridged) {
      var target = String(name || '').toLowerCase();
      var vals = [];
      for (var i = 0; i < st.respHeaders.length; i++) {
        if (String(st.respHeaders[i][0]).toLowerCase() === target) {
          vals.push(st.respHeaders[i][1]);
        }
      }
      return vals.length ? vals.join(', ') : null;
    }
    return origGetRespHeader.apply(this, arguments);
  };

  OrigXHR.prototype.getAllResponseHeaders = function () {
    var st = this.__yueState;
    if (st && st.bridged) {
      var lines = [];
      for (var i = 0; i < st.respHeaders.length; i++) {
        lines.push(st.respHeaders[i][0] + ': ' + st.respHeaders[i][1]);
      }
      return lines.join('\r\n');
    }
    return origGetAllRespHeaders.apply(this, arguments);
  };

  OrigXHR.prototype.abort = function () {
    if (this.__yueState) {
      this.__yueState.aborted = true;
    }
    return origAbort.apply(this, arguments);
  };

  OrigXHR.prototype.send = function (body) {
    var st = this.__yueState;
    if (!st || !isSameOriginTextEligible(this)) {
      return origSend.apply(this, arguments);
    }
    if (body !== undefined && body !== null && typeof body !== 'string') {
      // Binary/FormData/Blob body -> let native WebView handle as usual
      return origSend.apply(this, arguments);
    }
    st.sendArgs = Array.prototype.slice.call(arguments);
    st.bridged = true;
    var id = nextId++;
    pending[id] = { xhr: this };
    try {
      window.__yueXhrChannel.postMessage(JSON.stringify({
        id: id,
        method: st.method,
        url: st.resolvedUrl,
        pageUrl: location.href,
        headers: st.headers,
        body: (body === undefined || body === null) ? null : String(body)
      }));
    } catch (_) {
      delete pending[id];
      st.bridged = false;
      return origSend.apply(this, arguments);
    }
  };
})();
