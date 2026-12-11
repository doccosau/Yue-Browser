(function () {
  'use strict';
  if (window.__yueYtAdShieldInstalled) return;
  window.__yueYtAdShieldInstalled = true;

  var AD_KEYS = {
    adPlacements: 1,
    playerAds: 1,
    adSlots: 1,
    adBreakHeartbeatParams: 1
  };
  var AD_RENDERERS = {
    adSlotRenderer: 1,
    promotedSparklesWebRenderer: 1,
    promotedSparklesTextSearchRenderer: 1,
    compactPromotedVideoRenderer: 1,
    promotedVideoRenderer: 1,
    displayAdRenderer: 1,
    inFeedAdLayoutRenderer: 1,
    actionCompanionAdRenderer: 1,
    linearAdSequenceRenderer: 1,
    instreamVideoAdRenderer: 1,
    playerLegacyDesktopWatchAdsRenderer: 1
  };

  function isEnabled() {
    return window.__yueShieldsDisabled !== true;
  }

  function pruneAds(obj, depth) {
    if (!obj || typeof obj !== 'object' || depth > 14) return obj;
    if (Array.isArray(obj)) {
      var writeIdx = 0;
      for (var i = 0; i < obj.length; i++) {
        var item = obj[i];
        if (item && typeof item === 'object') {
          var drop = false;
          for (var rk in AD_RENDERERS) {
            if (Object.prototype.hasOwnProperty.call(item, rk)) {
              drop = true;
              break;
            }
          }
          if (drop) continue;
          pruneAds(item, depth + 1);
        }
        obj[writeIdx++] = item;
      }
      obj.length = writeIdx;
      return obj;
    }
    for (var k in obj) {
      if (!Object.prototype.hasOwnProperty.call(obj, k)) continue;
      if (AD_KEYS[k]) {
        delete obj[k];
      } else if (obj[k] && typeof obj[k] === 'object') {
        pruneAds(obj[k], depth + 1);
      }
    }
    return obj;
  }

  function trapGlobalJson(propName) {
    try {
      var val = window[propName];
      if (val && typeof val === 'object' && isEnabled()) {
        pruneAds(val, 0);
      }
      Object.defineProperty(window, propName, {
        configurable: true,
        enumerable: true,
        get: function () { return val; },
        set: function (next) {
          if (next && typeof next === 'object' && isEnabled()) {
            try { pruneAds(next, 0); } catch (_) {}
          }
          val = next;
        }
      });
    } catch (_) {}
  }

  trapGlobalJson('ytInitialPlayerResponse');
  trapGlobalJson('ytInitialData');

  // Wrap fetch() for YouTube API endpoints to strip adPlacements / adSlots before player consumes them
  var origFetch = window.fetch;
  if (typeof origFetch === 'function') {
    window.fetch = function (input, init) {
      var url = '';
      try {
        url = typeof input === 'string' ? input : (input && input.url ? input.url : '');
      } catch (_) {}
      var p = origFetch.apply(this, arguments);
      if (!isEnabled() || url.indexOf('/youtubei/v1/') === -1) return p;
      if (
        url.indexOf('/player') === -1 &&
        url.indexOf('/get_watch') === -1 &&
        url.indexOf('/next') === -1 &&
        url.indexOf('/browse') === -1 &&
        url.indexOf('/search') === -1
      ) {
        return p;
      }
      return p.then(function (resp) {
        try {
          if (!resp || !resp.ok) return resp;
          var ct = resp.headers && resp.headers.get('content-type') || '';
          if (ct.indexOf('json') === -1) return resp;
          var clone = resp.clone();
          return clone.text().then(function (txt) {
            if (
              txt.indexOf('adPlacements') === -1 &&
              txt.indexOf('playerAds') === -1 &&
              txt.indexOf('adSlots') === -1 &&
              txt.indexOf('adSlotRenderer') === -1 &&
              txt.indexOf('promotedSparkles') === -1
            ) {
              return resp;
            }
            var parsed = JSON.parse(txt);
            pruneAds(parsed, 0);
            var headers = new Headers(resp.headers);
            headers.delete('content-length');
            var wrapped = new Response(JSON.stringify(parsed), {
              status: resp.status,
              statusText: resp.statusText,
              headers: headers
            });
            try {
              if (resp.url) Object.defineProperty(wrapped, 'url', { value: resp.url });
            } catch (_) {}
            return wrapped;
          }).catch(function () { return resp; });
        } catch (_) {
          return resp;
        }
      });
    };
  }

  // Zero-flash cosmetic CSS for YouTube ad banners, promoted feed cards & anti-adblock dialogs
  function ensureCss() {
    if (!isEnabled()) {
      var existing = document.getElementById('__yue_yt_ad_css');
      if (existing) existing.remove();
      return;
    }
    if (document.getElementById('__yue_yt_ad_css')) return;
    var style = document.createElement('style');
    style.id = '__yue_yt_ad_css';
    style.textContent =
      'ytm-promoted-sparkles-web-renderer,ytm-promoted-video-renderer,' +
      'ytm-companion-ad-renderer,ad-slot-renderer,ytm-ad-slot-renderer,' +
      'ytd-ad-slot-renderer,ytd-in-feed-ad-layout-renderer,ytd-promoted-sparkles-web-renderer,' +
      'ytd-enforcement-message-view-model,yt-mealbar-promo-renderer,' +
      '.ad-container,.ytp-ad-overlay-container,.ytp-ad-text-overlay,.ytp-ad-module' +
      '{display:none!important;visibility:hidden!important;height:0!important;overflow:hidden!important;}';
    (document.head || document.documentElement).appendChild(style);
  }

  function dismissEnforcementPopups() {
    var enforcements = document.querySelectorAll('ytd-enforcement-message-view-model');
    if (enforcements && enforcements.length) {
      for (var i = 0; i < enforcements.length; i++) {
        var dlg = enforcements[i].closest('tp-yt-paper-dialog, ytd-popup-container > *');
        if (dlg) try { dlg.remove(); } catch (_) {}
        else try { enforcements[i].remove(); } catch (_) {}
      }
      var backdrop = document.querySelector('tp-yt-iron-overlay-backdrop');
      if (backdrop) try { backdrop.remove(); } catch (_) {}
      var vid = document.querySelector('.html5-video-player video');
      if (vid && vid.paused) try { vid.play(); } catch (_) {}
    }
  }

  var prevMuted = null;
  var adPollTimer = null;
  function skipActiveAdIfAny() {
    if (!isEnabled()) return;
    dismissEnforcementPopups();
    var player = document.querySelector('.html5-video-player');
    if (!player) return;
    var showingAd = player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting');
    var v = player.querySelector('video');
    if (showingAd) {
      if (v) {
        if (prevMuted === null) prevMuted = v.muted;
        v.muted = true;
        if (isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.15) {
          try { v.currentTime = v.duration - 0.05; } catch (_) {}
        }
      }
      var skipBtn = document.querySelector(
        '.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-ad-skip-button-slot button'
      );
      if (skipBtn) {
        try { skipBtn.click(); } catch (_) {}
      }
    } else if (prevMuted !== null && v) {
      v.muted = prevMuted;
      prevMuted = null;
    }
  }

  var videoWatchObs = null;

  function syncAdPollTimer() {
    var hasVid = !!document.querySelector('video');
    if (isEnabled() && hasVid) {
      if (!adPollTimer) adPollTimer = setInterval(skipActiveAdIfAny, 300);
      if (videoWatchObs) {
        try { videoWatchObs.disconnect(); } catch (_) {}
        videoWatchObs = null;
      }
    } else {
      if (adPollTimer) {
        clearInterval(adPollTimer);
        adPollTimer = null;
      }
      if (isEnabled() && !videoWatchObs && window.MutationObserver && document.documentElement) {
        videoWatchObs = new MutationObserver(function () {
          if (document.querySelector('video')) syncAdPollTimer();
        });
        try { videoWatchObs.observe(document.documentElement, { childList: true, subtree: true }); } catch (_) {}
      }
    }
  }

  window.__yueSetYtShields = function (enabled) {
    window.__yueShieldsDisabled = !enabled;
    ensureCss();
    syncAdPollTimer();
  };

  if (document.documentElement) {
    ensureCss();
  } else {
    document.addEventListener('DOMContentLoaded', ensureCss, { once: true });
  }
  syncAdPollTimer();
})();
