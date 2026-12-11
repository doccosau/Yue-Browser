(function () {
  'use strict';
  if (window.__yueDocStartBooted) return;
  window.__yueDocStartBooted = true;

  var isTop = (window.top === window.self);
  var bgEnabled = (typeof window.__yueInitBgPlay === 'boolean') ? window.__yueInitBgPlay : false;
  var bgGuardUntil = 0;
  var inBackground = false;
  var pipGuard = false;
  var lastUserTapMs = 0;
  var lastPlayingMs = 0;
  var lastTimeSyncMs = 0;
  var lastAutoResumeMs = 0;
  var stopSuppressUntil = 0;
  var userPausedExplicitly = false;
  var titleMutatedOnSpa = false;
  var lastObservedHref = location.href;
  var activeMedia = null;
  var fsPipActive = false;
  var pipSheet = null;
  var pipStyleEl = null;
  var lastPipTarget = null;
  var seenMediaUrls = Object.create(null);

  function post(obj) {
    try {
      if (window.__yueChannel && typeof window.__yueChannel.postMessage === 'function') {
        window.__yueChannel.postMessage(JSON.stringify(obj));
      }
    } catch (_) {}
  }

  // 1. Document-Start Page Visibility & Focus Shield (runs BEFORE YouTube / Facebook / Bilibili initialize!)
  function shouldSpoofVisible() {
    return bgEnabled || fsPipActive;
  }

  var origHiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'hidden');
  var origWebkitHiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'webkitHidden');
  var origVisDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState');
  var origWebkitVisDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'webkitVisibilityState');
  var origHasFocus = Document.prototype.hasFocus;

  try {
    Object.defineProperty(Document.prototype, 'hidden', {
      configurable: true,
      get: function () { return shouldSpoofVisible() ? false : (origHiddenDesc && origHiddenDesc.get ? origHiddenDesc.get.call(this) : false); }
    });
    Object.defineProperty(Document.prototype, 'webkitHidden', {
      configurable: true,
      get: function () { return shouldSpoofVisible() ? false : (origWebkitHiddenDesc && origWebkitHiddenDesc.get ? origWebkitHiddenDesc.get.call(this) : false); }
    });
    Object.defineProperty(Document.prototype, 'visibilityState', {
      configurable: true,
      get: function () { return shouldSpoofVisible() ? 'visible' : (origVisDesc && origVisDesc.get ? origVisDesc.get.call(this) : 'visible'); }
    });
    Object.defineProperty(Document.prototype, 'webkitVisibilityState', {
      configurable: true,
      get: function () { return shouldSpoofVisible() ? 'visible' : (origWebkitVisDesc && origWebkitVisDesc.get ? origWebkitVisDesc.get.call(this) : 'visible'); }
    });
    if (typeof origHasFocus === 'function') {
      Document.prototype.hasFocus = function () {
        return shouldSpoofVisible() ? true : origHasFocus.call(this);
      };
    }
  } catch (_) {}

  // 1b. Intercept HTMLMediaElement.prototype.pause so YouTube's anti-PiP / anti-background JS
  // CANNOT pause the hardware VP9/H264 decoder every 250ms (eliminates the 3Hz PiP & BG audio stutter!).
  var origMediaPause = HTMLMediaElement.prototype.pause;
  try {
    HTMLMediaElement.prototype.pause = function () {
      var now = Date.now();
      var recentTap = (now - lastUserTapMs) <= 850;
      var protectedMode = bgEnabled && (fsPipActive || pipGuard || inBackground || now <= bgGuardUntil);
      if (protectedMode && !userPausedExplicitly && !recentTap && !this.ended && this === activeMedia) {
        // Silently absorb site-initiated anti-PiP/anti-background pause before it stalls AudioTrack/MediaCodec!
        return;
      }
      return origMediaPause.apply(this, arguments);
    };
  } catch (_) {}

  function armBgGuardAndResume() {
    var el = findTargetMedia();
    var recentlyPlaying = (Date.now() - lastPlayingMs) < 5000;
    if (!bgEnabled || userPausedExplicitly) return;
    if (!el && !recentlyPlaying) return;
    bgGuardUntil = Math.max(bgGuardUntil, Date.now() + 5000);
    if (el && el.paused && recentlyPlaying && !el.ended) {
      setTimeout(function () {
        try {
          var cur = findTargetMedia();
          if (cur && cur.paused && !cur.ended && !userPausedExplicitly && bgEnabled) {
            cur.play().catch(function () {});
          }
        } catch (_) {}
      }, 120);
    }
  }

  function blockWhenProtected(ev) {
    if (shouldSpoofVisible()) {
      armBgGuardAndResume();
      ev.stopImmediatePropagation();
    }
  }
  document.addEventListener('visibilitychange', blockWhenProtected, true);
  document.addEventListener('webkitvisibilitychange', blockWhenProtected, true);
  window.addEventListener('pagehide', blockWhenProtected, true);
  document.addEventListener('freeze', blockWhenProtected, true);
  window.addEventListener('blur', function (ev) {
    if (fsPipActive || (bgEnabled && ((activeMedia && !activeMedia.paused) || (Date.now() - lastPlayingMs) < 4000))) {
      armBgGuardAndResume();
      ev.stopImmediatePropagation();
    }
  }, true);

  // Track real intentional in-viewport taps (NEVER count bottom/side OS app-switch gesture swipes!)
  function isInsideSafeViewport(ev) {
    var x = typeof ev.clientX === 'number' ? ev.clientX : -1;
    var y = typeof ev.clientY === 'number' ? ev.clientY : -1;
    if (ev.changedTouches && ev.changedTouches.length) {
      x = ev.changedTouches[0].clientX;
      y = ev.changedTouches[0].clientY;
    }
    if (x < 0 || y < 0) return true;
    var w = window.innerWidth || 360;
    var h = window.innerHeight || 640;
    return x > 24 && x < (w - 24) && y > 36 && y < (h - 52);
  }
  function onTrustedTap(ev) {
    if (ev && ev.isTrusted && isInsideSafeViewport(ev)) {
      lastUserTapMs = Date.now();
    }
  }
  function onGestureCancelled() {
    lastUserTapMs = 0;
  }
  window.addEventListener('click', onTrustedTap, true);
  window.addEventListener('touchend', onTrustedTap, true);
  window.addEventListener('pointerup', onTrustedTap, true);
  window.addEventListener('keydown', function (ev) { if (ev && ev.isTrusted) lastUserTapMs = Date.now(); }, true);
  window.addEventListener('touchcancel', onGestureCancelled, true);
  window.addEventListener('pointercancel', onGestureCancelled, true);

  // 2. Capture navigator.mediaSession metadata for Lock Screen / Magic Capsule / Bluetooth notification
  var metaUrl = '';
  var metaTitle = '';
  var metaArtist = '';
  var metaArtwork = '';

  function absUrl(u) {
    if (!u || typeof u !== 'string') return '';
    u = u.trim();
    if (!u || u.startsWith('data:') || u.startsWith('blob:')) return '';
    try { return new URL(u, location.href).href; } catch (_) { return u; }
  }

  function emitTopMeta() {
    if (!isTop) return;
    post({
      type: 'TOP_MEDIA_META',
      title: collectTitle(),
      artist: collectArtist(),
      artwork: collectArtwork(),
      host: location.hostname || ''
    });
  }

  try {
    if (navigator.mediaSession) {
      var origDesc = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(navigator.mediaSession), 'metadata');
      if (origDesc && origDesc.set) {
        Object.defineProperty(navigator.mediaSession, 'metadata', {
          configurable: true,
          get: function () { return origDesc.get ? origDesc.get.call(this) : null; },
          set: function (val) {
            if (val) {
              metaUrl = location.href;
              metaTitle = val.title || '';
              metaArtist = val.artist || val.album || '';
              metaArtwork = '';
              if (val.artwork && val.artwork.length) {
                for (var ai = val.artwork.length - 1; ai >= 0; ai--) {
                  var cand = absUrl(val.artwork[ai] && val.artwork[ai].src);
                  if (cand) { metaArtwork = cand; break; }
                }
              }
            }
            origDesc.set.call(this, val);
            if (isTop) emitTopMeta();
            if (activeMedia && !activeMedia.paused) notifyMediaState(true, activeMedia);
          }
        });
      }
    }
  } catch (_) {}

  function hasFreshMeta() {
    return metaUrl && metaUrl === location.href;
  }

  function collectTitle() {
    if (hasFreshMeta() && metaTitle) return metaTitle;
    if (titleMutatedOnSpa && document.title) return document.title;
    var og = document.querySelector('meta[property="og:title"]');
    return document.title || (og && og.content) || location.hostname;
  }

  function collectArtist() {
    if (hasFreshMeta() && metaArtist) return metaArtist;
    var ch = document.querySelector(
      'ytm-slim-owner-renderer .slim-owner-channel-name,' +
      'ytm-slim-owner-renderer .slim-owner-icon-and-title,' +
      'ytd-channel-name #text, ytd-channel-name a, [itemprop="author"]'
    );
    return (ch && ch.textContent ? ch.textContent.trim() : '') || location.hostname;
  }

  function extractYoutubeThumbUrl() {
    var host = (location.hostname || '').toLowerCase();
    if (!host.endsWith('youtube.com') && host !== 'youtu.be') return '';
    try {
      var u = new URL(location.href);
      var vid = u.searchParams.get('v');
      if (!vid && host === 'youtu.be') {
        vid = u.pathname.replace(/^\/+/, '').split('/')[0];
      }
      if (!vid) {
        var m = u.pathname.match(/\/(?:shorts|live|embed)\/([A-Za-z0-9_-]{6,})/);
        if (m) vid = m[1];
      }
      if (vid && /^[A-Za-z0-9_-]{6,}$/.test(vid)) {
        return 'https://i.ytimg.com/vi/' + vid + '/hqdefault.jpg';
      }
    } catch (_) {}
    return '';
  }

  function collectArtwork() {
    if (hasFreshMeta() && metaArtwork) return metaArtwork;
    var ytThumb = extractYoutubeThumbUrl();
    if (ytThumb) return ytThumb;
    var cover = document.querySelector('.vinyl img, .cover img, .album img, img[class*="cover" i], img[class*="vinyl" i]');
    if (cover && cover.src) {
      var cu = absUrl(cover.src);
      if (cu) return cu;
    }
    var og = document.querySelector('meta[property="og:image"], link[rel="image_src"]');
    var ogUrl = og ? absUrl(og.content || og.href || '') : '';
    if (ogUrl) return ogUrl;
    var ico = document.querySelector('link[rel="apple-touch-icon"], link[rel~="icon"]');
    return ico ? absUrl(ico.href || '') : '';
  }

  if (isTop) {
    try {
      var lastTopTitle = document.title;
      var syncTopMeta = function () {
        if (location.href !== lastObservedHref) {
          lastObservedHref = location.href;
          titleMutatedOnSpa = false;
        }
        if (document.title && document.title !== lastTopTitle) {
          lastTopTitle = document.title;
          titleMutatedOnSpa = true;
          metaUrl = '';
          metaTitle = '';
          emitTopMeta();
        }
      };
      var tObserver = new MutationObserver(syncTopMeta);
      var observeTitle = function () {
        var tEl = document.querySelector('title');
        if (tEl) tObserver.observe(tEl, { childList: true, characterData: true, subtree: true });
      };
      if (document.head) observeTitle();
      else document.addEventListener('DOMContentLoaded', observeTitle, { once: true });
      window.addEventListener('popstate', function () { setTimeout(emitTopMeta, 150); });
    } catch (_) {}
  }

  function bestMediaUrl(el) {
    if (!el) return '';
    var src = el.currentSrc || el.src || '';
    if (src && !src.startsWith('blob:')) return src;
    var s = el.querySelector && el.querySelector('source[src]');
    return (s && s.src && !s.src.startsWith('blob:')) ? s.src : '';
  }

  function notifyMediaState(playing, el, isSeeked) {
    var dur = (el && isFinite(el.duration) && el.duration > 0) ? Math.floor(el.duration * 1000) : 0;
    var pos = (el && isFinite(el.currentTime)) ? Math.floor(el.currentTime * 1000) : 0;
    var isVideo = el && el.tagName === 'VIDEO';
    var w = isVideo ? (el.videoWidth || 0) : 0;
    var h = isVideo ? (el.videoHeight || 0) : 0;
    post({
      type: 'MEDIA_STATE',
      isTop: isTop,
      playing: !!playing,
      isVideo: !!isVideo,
      seeked: !!isSeeked,
      title: collectTitle(),
      artist: collectArtist(),
      artwork: collectArtwork(),
      durationMs: dur,
      positionMs: pos,
      videoW: w,
      videoH: h,
      src: bestMediaUrl(el)
    });
  }

  // 3. Listen to BOTH <video> and <audio> events (main frame + iframes!)
  function isMediaEl(el) {
    return el && (el.tagName === 'VIDEO' || el.tagName === 'AUDIO');
  }

  document.addEventListener('play', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t)) return;
    activeMedia = t;
    userPausedExplicitly = false;
    lastPlayingMs = Date.now();
    notifyMediaState(true, t);
    var src = bestMediaUrl(t);
    if (src) reportSniffed(src, t.tagName === 'VIDEO' ? 'video' : 'audio', false);
  }, true);

  document.addEventListener('playing', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t)) return;
    activeMedia = t;
    userPausedExplicitly = false;
    lastPlayingMs = Date.now();
    notifyMediaState(true, t);
  }, true);

  document.addEventListener('timeupdate', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t) || t.paused) return;
    activeMedia = t;
    var now = Date.now();
    lastPlayingMs = now;
    if (now - lastTimeSyncMs >= 3000) {
      lastTimeSyncMs = now;
      notifyMediaState(true, t, false);
    }
  }, true);

  document.addEventListener('seeked', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t)) return;
    lastTimeSyncMs = Date.now();
    notifyMediaState(!t.paused, t, true);
  }, true);

  document.addEventListener('pause', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t)) return;
    var now = Date.now();
    var recentTap = (now - lastUserTapMs) <= 850;
    var protectedMode = bgEnabled && (fsPipActive || inBackground || now <= bgGuardUntil);
    // Rate-limited Smart Auto-Resume Guard (max 1 resume attempt per 900ms — NEVER stutters in a tight loop!)
    if (protectedMode && !recentTap && !userPausedExplicitly && !t.ended && (now - lastAutoResumeMs) > 900) {
      lastAutoResumeMs = now;
      setTimeout(function () {
        try {
          if (t.paused && !t.ended && !userPausedExplicitly && bgEnabled) {
            t.play().catch(function () {});
          }
        } catch (_) {}
      }, 120);
      return;
    }
    if (Date.now() < stopSuppressUntil) return;
    notifyMediaState(false, t);
  }, true);

  document.addEventListener('ended', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t)) return;
    if (Date.now() < stopSuppressUntil) return;
    notifyMediaState(false, t);
  }, true);

  // Forward control commands from top frame to child iframes (strictly require ev.source === window.top)
  window.addEventListener('message', function (ev) {
    try {
      if (window.top && ev.source !== window.top) return;
      var d = ev.data;
      if (d && d.__yueFwd === 1 && typeof window.__yueControl === 'function') {
        window.__yueControl(d.cmd, d.arg, true);
      }
    } catch (_) {}
  });

  function isLikelyHlsPath(u) {
    try {
      var p = new URL(u, location.href).pathname.toLowerCase();
      return /\.m3u8$/i.test(p);
    } catch (_) { return false; }
  }

  function isLikelyResourceMediaPath(u) {
    try {
      var p = new URL(u, location.href).pathname.toLowerCase();
      return /\.(mp4|m3u8|mpd|webm|mp3|m4a|flac|ogg|vtt|srt)$/i.test(p);
    } catch (_) { return false; }
  }

  // 4. Disguised HLS (#EXTM3U) & Multi-Media Sniffer (deduplicated fetch/XHR wrappers)
  function reportSniffed(url, hintType, confirmedHls) {
    if (!url || typeof url !== 'string') return;
    if (!url.startsWith('http://') && !url.startsWith('https://')) {
      try { url = new URL(url, location.href).href; } catch (_) { return; }
    }
    var key = (confirmedHls ? 'H:' : 'M:') + url;
    if (seenMediaUrls[key]) return;
    seenMediaUrls[key] = 1;
    post({
      type: 'SNIFF_MEDIA',
      url: url,
      hintType: hintType || '',
      confirmedHls: !!confirmedHls
    });
  }

  try {
    var origFetch = window.fetch;
    if (typeof origFetch === 'function') {
      window.fetch = function () {
        var args = arguments;
        var reqUrl = (typeof args[0] === 'string') ? args[0] : (args[0] && args[0].url ? args[0].url : '');
        var p = origFetch.apply(this, args);
        if (reqUrl) {
          p.then(function (resp) {
            try {
              var ct = ((resp.headers && resp.headers.get('content-type')) || '').toLowerCase();
              if (ct.indexOf('mpegurl') >= 0 || isLikelyHlsPath(reqUrl)) {
                resp.clone().text().then(function (txt) {
                  if (txt && txt.trimStart().startsWith('#EXTM3U')) {
                    reportSniffed(resp.url || reqUrl, 'video', true);
                  }
                }).catch(function () {});
              }
            } catch (_) {}
          }).catch(function () {});
        }
        return p;
      };
    }
  } catch (_) {}

  try {
    var origOpen = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function (method, url) {
      this.__yueUrl = typeof url === 'string' ? url : '';
      if (!this.__yueHooked) {
        this.__yueHooked = true;
        this.addEventListener('load', function () {
          try {
            if (!this.responseType || this.responseType === 'text') {
              var txt = this.responseText;
              if (txt && txt.length >= 7 && txt.trimStart().startsWith('#EXTM3U')) {
                reportSniffed(this.responseURL || this.__yueUrl, 'video', true);
              }
            }
          } catch (_) {}
        });
      }
      return origOpen.apply(this, arguments);
    };
  } catch (_) {}

  function probeAllDomMedia() {
    var els = document.querySelectorAll('video, audio, source');
    for (var i = 0; i < els.length; i++) {
      var u = els[i].currentSrc || els[i].src || '';
      if (u && (u.startsWith('http://') || u.startsWith('https://'))) {
        var hint = els[i].tagName === 'AUDIO' ? 'audio' : 'video';
        reportSniffed(u, hint, isLikelyHlsPath(u));
      }
    }
    var imgs = document.querySelectorAll('img');
    var imgCount = 0;
    for (var j = 0; j < imgs.length && imgCount < 30; j++) {
      var im = imgs[j];
      var imgUrl = im.currentSrc || im.src || '';
      if ((im.naturalWidth >= 240 && im.naturalHeight >= 180) && imgUrl && imgUrl.startsWith('http')) {
        reportSniffed(imgUrl, 'image', false);
        imgCount++;
      }
    }
    try {
      var perf = performance.getEntriesByType('resource');
      for (var k = 0; k < perf.length; k++) {
        var n = perf[k].name || '';
        if (isLikelyResourceMediaPath(n)) {
          reportSniffed(n, '', isLikelyHlsPath(n));
        }
      }
    } catch (_) {}
  }

  // 5. Black-Screen-Proof Zero-Overlay Video PiP Isolation
  // (NEVER injects an opaque black div over document.body which could cover YouTube's stacking context!)
  function setFsPipClean(active, resume) {
    if (!active) {
      fsPipActive = false;
      lastPipTarget = null;
      var oldMarked = document.querySelectorAll('[data-yue-pip-target],[data-yue-pip-chain]');
      for (var i = 0; i < oldMarked.length; i++) {
        oldMarked[i].removeAttribute('data-yue-pip-target');
        oldMarked[i].removeAttribute('data-yue-pip-chain');
      }
      if (pipSheet && document.adoptedStyleSheets) {
        try {
          document.adoptedStyleSheets = document.adoptedStyleSheets.filter(function (s) { return s !== pipSheet; });
        } catch (_) {}
      }
      if (pipStyleEl && pipStyleEl.parentNode) pipStyleEl.parentNode.removeChild(pipStyleEl);
      pipStyleEl = null;
      return;
    }

    var target = (activeMedia && activeMedia.isConnected && activeMedia.tagName === 'VIDEO')
      ? activeMedia
      : null;
    if (!target) {
      var vids = document.querySelectorAll('video');
      var bestArea = 0;
      for (var vi = 0; vi < vids.length; vi++) {
        var v = vids[vi];
        var rect = v.getBoundingClientRect ? v.getBoundingClientRect() : null;
        var area = rect ? (rect.width * rect.height) : ((v.videoWidth || 0) * (v.videoHeight || 0));
        if (!v.paused && area > 0) { target = v; break; }
        if (area > bestArea) { bestArea = area; target = v; }
      }
    }
    if (!target && isTop) {
      var iframes = document.querySelectorAll('iframe');
      var bestIfArea = 0;
      for (var ii = 0; ii < iframes.length; ii++) {
        var ifr = iframes[ii];
        var r = ifr.getBoundingClientRect ? ifr.getBoundingClientRect() : null;
        var a = r ? (r.width * r.height) : 0;
        if (a > bestIfArea && r.width >= 160 && r.height >= 90) {
          bestIfArea = a;
          target = ifr;
        }
      }
    }
    if (!target) return;
    if (fsPipActive && lastPipTarget === target) {
      if (resume && target.tagName === 'VIDEO' && target.paused && !userPausedExplicitly) {
        try { target.play().catch(function () {}); } catch (_) {}
      }
      return;
    }

    fsPipActive = true;
    lastPipTarget = target;
    target.setAttribute('data-yue-pip-target', '1');
    var cur = target.parentNode || target.host;
    while (cur) {
      if (cur.nodeType === 1 && cur !== document.documentElement && cur !== document.body) {
        cur.setAttribute('data-yue-pip-chain', '1');
      }
      cur = cur.parentNode || cur.host || null;
    }

    var css = 'html,body{background:#000!important;overflow:hidden!important;}'
      + 'ytm-mobile-topbar-renderer,ytm-pivot-bar-renderer,#header-bar,.watch-below-the-player,.ytp-chrome-top,.ytp-chrome-bottom{display:none!important;}'
      + '[data-yue-pip-chain]{transform:none!important;filter:none!important;isolation:auto!important;clip-path:none!important;overflow:visible!important;z-index:2147483647!important;}'
      + '[data-yue-pip-target]{position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;max-width:100vw!important;max-height:100vh!important;object-fit:contain!important;background:#000!important;z-index:2147483647!important;border:0!important;}';
    var applied = false;
    try {
      if (typeof CSSStyleSheet !== 'undefined' && document.adoptedStyleSheets) {
        if (!pipSheet) pipSheet = new CSSStyleSheet();
        pipSheet.replaceSync(css);
        if (document.adoptedStyleSheets.indexOf(pipSheet) < 0) {
          document.adoptedStyleSheets = document.adoptedStyleSheets.concat([pipSheet]);
        }
        applied = true;
      }
    } catch (_) {}
    if (!applied && !pipStyleEl) {
      pipStyleEl = document.createElement('style');
      pipStyleEl.textContent = css;
      (document.head || document.documentElement).appendChild(pipStyleEl);
    }
    if (resume && target.tagName === 'VIDEO' && target.paused && !userPausedExplicitly) {
      try { target.play().catch(function () {}); } catch (_) {}
    }
  }

  // 6. Control API invoked exclusively from Kotlin via evaluateJavascript
  function findTargetMedia() {
    if (activeMedia && activeMedia.isConnected) return activeMedia;
    var list = document.querySelectorAll('video, audio');
    for (var i = 0; i < list.length; i++) {
      if (!list[i].paused) return list[i];
    }
    return list[0] || null;
  }

  window.__yueControl = function (cmd, arg, fromFwd) {
    if (!fromFwd && isTop && window.frames && window.frames.length) {
      for (var f = 0; f < window.frames.length; f++) {
        try { window.frames[f].postMessage({ __yueFwd: 1, cmd: cmd, arg: arg }, '*'); } catch (_) {}
      }
    }
    var el = findTargetMedia();
    switch (cmd) {
      case 'SET_BG': bgEnabled = !!arg; break;
      case 'ENTER_FG':
        inBackground = false;
        pipGuard = false;
        break;
      case 'SET_PIP_GUARD':
        pipGuard = !!arg;
        break;
      case 'ENTER_BG_WINDOW':
        inBackground = true;
        armBgGuardAndResume();
        break;
      case 'PLAY':
        userPausedExplicitly = false;
        if (el) { try { el.play().catch(function () {}); } catch (_) {} }
        break;
      case 'PAUSE':
        userPausedExplicitly = true;
        if (arg === 'stop') stopSuppressUntil = Date.now() + 1200;
        if (el) { try { origMediaPause.call(el); } catch (_) {} }
        break;
      case 'TOGGLE':
        if (el) {
          if (el.paused) {
            userPausedExplicitly = false;
            try { el.play().catch(function () {}); } catch (_) {}
          } else {
            userPausedExplicitly = true;
            try { origMediaPause.call(el); } catch (_) {}
          }
        }
        break;
      case 'SEEK_BY':
        if (el && isFinite(el.currentTime)) {
          var nextT = Math.max(0, el.currentTime + (Number(arg) || 0));
          if (isFinite(el.duration) && el.duration > 0) nextT = Math.min(el.duration, nextT);
          el.currentTime = nextT;
        }
        break;
      case 'SEEK_TO':
        if (el && isFinite(el.currentTime)) {
          var targetT = Math.max(0, Number(arg) || 0);
          if (isFinite(el.duration) && el.duration > 0) targetT = Math.min(el.duration, targetT);
          el.currentTime = targetT;
        }
        break;
      case 'NEXT':
        var nextBtn = document.querySelector('.ytp-next-button, button[aria-label*="Next"], button[aria-label*="Tiếp"], button[aria-label*="Sau"], button[title*="Next"], button[title*="Tiếp"], [data-action="next"], .next-btn, .btn-next');
        if (nextBtn) nextBtn.click();
        break;
      case 'PREV':
        var prevBtn = document.querySelector('.ytp-prev-button, button[aria-label*="Previous"], button[aria-label*="Trước"], button[title*="Prev"], button[title*="Trước"], [data-action="prev"], .prev-btn, .btn-prev');
        if (prevBtn) prevBtn.click();
        break;
      case 'PROBE_MEDIA':
        probeAllDomMedia();
        break;
      case 'FS_PIP':
        setFsPipClean(!!(arg && arg.active), !!(arg && arg.resume));
        break;
    }
  };
})();
