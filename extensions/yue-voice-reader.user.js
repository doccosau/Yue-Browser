// ==UserScript==
// @name         Yue Voice — Đọc truyện & Báo
// @namespace    https://doccosau.github.io/Yue-Browser/
// @version      1.1.0
// @description  Nghe đọc truyện chữ và báo mạng bằng giọng đọc hệ thống Android hoặc Gemini AI TTS (BYOK). Có bảng tùy chỉnh chuyên sâu, chọn giọng, hẹn giờ tắt và tự chuyển chương.
// @author       Yue Browser Official Team
// @icon         data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAGAAAABgCAYAAADimHc4AAABpUlEQVR42u3d0VFCMRBGYcnQhEVIYfIilfhkYzZhGdiAM1yEZP/cfOeZgd092SyBMBze3j+uLyijKQEBBIAAAkAAASCAABBAAAggAAQQAAIIAAEEgAAC0IfjTMF+f31ufuzpfJkip0PytZR7Cj6rkEgBzyx8uogoAT0LnyoiQsDIwqeJaCsXP+H128rJJ8RRsgU9kvCWLaP3808t4D/FeaQoo18vWkD1QSrxIBf5UUSv5BMPY8M6YMvqG1mglHjaisUfMcxjBCQWP0lC+Qyo3pd3fRK+tXpShuKtOHp2wVTfB2yU/vNHgV9T422rr/7qLmiJya40D1rF6p94e1vjJLwSbYU2T45PB+ytA/a6//fK75je3hXv60/ny7CFZAtaaQjPsj2NjLPtObkZ4msVwadKqIi/Va2cNAlV8RvCq52EQQABIIAAEEAACCCAABBAAAggACXEX85NvlirAwgAAWaAmRHRAffeepvtBxq94m8VScz+A41nxt9GJzH79fRnx3/wV4beBREAAggAAQSAAAJAAAEggAAQQAAIIAAEEAACCEAffgFNXZ5Ngy12ZwAAAABJRU5ErkJggg==
// @match        https://*/*
// @match        http://*/*
// @run-at       document-idle
// @noframes
// @grant        GM_tts
// @grant        GM_xmlhttpRequest
// @grant        GM_getValue
// @grant        GM_setValue
// @grant        GM_registerMenuCommand
// @grant        GM_addStyle
// @connect      generativelanguage.googleapis.com
// ==/UserScript==

(function () {
  'use strict';

  if (typeof GM_tts === 'undefined' || !GM_tts || typeof GM_tts.speak !== 'function') {
    return;
  }

  function initPref(key, fallback) {
    var val = GM_getValue(key, undefined);
    if (val === undefined || val === null) {
      GM_setValue(key, fallback);
      return fallback;
    }
    return val;
  }

  // Persisted settings (all editable in Pro UI AND in Yue's Extension Custom Settings sheet)
  function getEngineMode() { return String(initPref('tts_engine', 'android')); } // 'android' | 'gemini'
  function getRate() {
    var r = parseFloat(initPref('tts_rate', '1.0'));
    return isFinite(r) ? Math.min(2.2, Math.max(0.6, r)) : 1.0;
  }
  function getPitch() {
    var p = parseFloat(initPref('tts_pitch', '1.0'));
    return isFinite(p) ? Math.min(1.6, Math.max(0.6, p)) : 1.0;
  }
  function getAndroidVoice() { return String(initPref('android_voice', '')); }
  function getGeminiKey() { return String(initPref('gemini_api_key', '')); }
  function getGeminiModel() { return String(initPref('gemini_model', 'gemini-3.8-flash-tts')); }
  function getGeminiVoice() { return String(initPref('gemini_voice', 'Aoede')); }
  function getAutoNext() { return !!initPref('auto_next_chapter', true); }
  function getHighlight() { return !!initPref('highlight_paragraph', true); }
  function getShowFab() { return !!initPref('show_fab_button', true); }
  function getSkipJunk() { return !!initPref('skip_junk_lines', true); }
  function getSleepMinutes() {
    var m = parseInt(initPref('sleep_minutes', '0'), 10);
    return isFinite(m) && m >= 0 ? m : 0;
  }

  var GEMINI_MODELS = [
    'gemini-3.8-flash-tts',
    'gemini-3.8-flash-lite-tts',
    'gemini-3.1-flash-tts-preview',
    'gemini-2.5-flash-tts',
    'gemini-2.5-pro-tts'
  ];
  var GEMINI_VOICES = ['Aoede', 'Charon', 'Fenrir', 'Kore', 'Puck', 'Zephyr'];
  var SPEEDS = [1.0, 1.25, 1.5, 1.75, 2.0];

  var state = {
    playing: false,
    paused: false,
    chunks: [],
    index: 0,
    activeEl: null,
    playerEl: null,
    fabEl: null,
    settingsEl: null,
    audioEl: null,
    audioUrl: null,
    prefetchCache: Object.create(null),
    sleepTimerId: null,
    missingWarned: false
  };

  GM_addStyle([
    ':root { --yv-bg: #F3F5F1; --yv-card: #FFFFFF; --yv-pill: #E8EEEA; --yv-text: #151F24; --yv-sub: #52616A; --yv-accent: #2D6A70; --yv-on-accent: #FFFFFF; --yv-accent-soft: rgba(45,106,112,0.12); --yv-border: rgba(21,31,36,0.08); }',
    '@media (prefers-color-scheme: dark) { :root { --yv-bg: #0F1723; --yv-card: #16202F; --yv-pill: #1E2B3D; --yv-text: #EEF2F5; --yv-sub: #98A7B5; --yv-accent: #56B4BC; --yv-on-accent: #0B141A; --yv-accent-soft: rgba(86,180,188,0.16); --yv-border: rgba(238,242,245,0.10); } }',
    '.yue-tts-active { background: var(--yv-accent-soft) !important; border-radius: 8px; transition: background 0.25s ease; }',
    '#yue-tts-fab { position: fixed; right: 16px; bottom: 86px; z-index: 2147483640; width: 46px; height: 46px; border-radius: 16px; background: var(--yv-accent); color: var(--yv-on-accent); border: 1px solid var(--yv-border); box-shadow: 0 8px 22px rgba(15,23,35,0.24); display: flex; align-items: center; justify-content: center; cursor: pointer; }',
    '#yue-tts-player { position: fixed; left: 12px; right: 12px; bottom: 14px; z-index: 2147483644; max-width: 520px; margin: 0 auto; padding: 12px 14px; border-radius: 22px; background: var(--yv-card); color: var(--yv-text); border: 1px solid var(--yv-border); box-shadow: 0 14px 36px rgba(15,23,35,0.22); font-family: system-ui, -apple-system, sans-serif; display: flex; flex-direction: column; gap: 9px; }',
    '#yue-tts-player .yt-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 13px; }',
    '#yue-tts-player .yt-title { font-weight: 600; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; flex: 1; color: var(--yv-text); }',
    '#yue-tts-player .yt-prog { font-size: 11.5px; color: var(--yv-sub); font-variant-numeric: tabular-nums; }',
    '#yue-tts-player .yt-controls { display: flex; align-items: center; gap: 6px; }',
    '#yue-tts-player button { border: none; background: var(--yv-pill); color: var(--yv-text); height: 36px; padding: 0 11px; border-radius: 12px; font-size: 12px; font-weight: 600; cursor: pointer; }',
    '#yue-tts-player button.yt-main { background: var(--yv-accent); color: var(--yv-on-accent); flex: 1; }',
    '#yue-tts-modal-bg { position: fixed; inset: 0; z-index: 2147483647; background: rgba(9, 14, 22, 0.54); backdrop-filter: blur(6px); display: flex; align-items: flex-end; justify-content: center; padding: 10px; font-family: system-ui, -apple-system, sans-serif; }',
    '#yue-tts-modal { width: 100%; max-width: 520px; max-height: 86vh; overflow-y: auto; border-radius: 24px; background: var(--yv-bg); color: var(--yv-text); border: 1px solid var(--yv-border); box-shadow: 0 24px 60px rgba(0,0,0,0.32); padding: 10px 16px 18px; display: flex; flex-direction: column; gap: 12px; box-sizing: border-box; }',
    '#yue-tts-modal * { box-sizing: border-box; font-family: inherit; }',
    '#yue-tts-modal .ym-handle { width: 38px; height: 4px; border-radius: 99px; background: var(--yv-border); margin: 2px auto 4px; }',
    '#yue-tts-modal .ym-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }',
    '#yue-tts-modal .ym-title { font-size: 16.5px; font-weight: 700; color: var(--yv-text); }',
    '#yue-tts-modal .ym-sec { font-size: 12px; font-weight: 600; color: var(--yv-accent); margin-top: 2px; padding-left: 2px; }',
    '#yue-tts-modal .ym-card { background: var(--yv-card); border-radius: 18px; padding: 12px 14px; border: 1px solid var(--yv-border); display: flex; flex-direction: column; gap: 11px; }',
    '#yue-tts-modal .ym-row { display: flex; align-items: center; justify-content: space-between; gap: 10px; font-size: 13.5px; color: var(--yv-text); }',
    '#yue-tts-modal .ym-seg { display: flex; gap: 6px; background: var(--yv-pill); padding: 4px; border-radius: 14px; }',
    '#yue-tts-modal .ym-pill { flex: 1; border: none; background: transparent; color: var(--yv-sub); border-radius: 11px; padding: 8px 10px; font-size: 12.5px; font-weight: 600; cursor: pointer; text-align: center; }',
    '#yue-tts-modal .ym-pill.is-on { background: var(--yv-card); color: var(--yv-accent); box-shadow: 0 2px 6px rgba(0,0,0,0.08); }',
    '#yue-tts-modal input[type="password"], #yue-tts-modal input[type="text"], #yue-tts-modal select { width: 100%; background: var(--yv-pill); color: var(--yv-text); border: 1px solid var(--yv-border); border-radius: 13px; padding: 10px 12px; font-size: 13px; }',
    '#yue-tts-modal input[type="range"] { width: 100%; accent-color: var(--yv-accent); }',
    '#yue-tts-modal .ym-switch { appearance: none; -webkit-appearance: none; width: 44px; height: 26px; border-radius: 99px; background: var(--yv-pill); border: 1px solid var(--yv-border); position: relative; cursor: pointer; flex-shrink: 0; transition: background 0.2s ease; }',
    '#yue-tts-modal .ym-switch::after { content: ""; position: absolute; top: 3px; left: 3px; width: 18px; height: 18px; border-radius: 50%; background: var(--yv-sub); transition: transform 0.2s ease, background 0.2s ease; }',
    '#yue-tts-modal .ym-switch:checked { background: var(--yv-accent); border-color: var(--yv-accent); }',
    '#yue-tts-modal .ym-switch:checked::after { transform: translateX(18px); background: var(--yv-on-accent); }',
    '#yue-tts-modal .ym-btn { border: none; border-radius: 14px; padding: 11px 14px; font-size: 13.5px; font-weight: 600; cursor: pointer; background: var(--yv-accent); color: var(--yv-on-accent); }',
    '#yue-tts-modal .ym-btn-soft { border: none; border-radius: 12px; padding: 9px 12px; font-size: 12.5px; font-weight: 600; cursor: pointer; background: var(--yv-pill); color: var(--yv-text); }',
    '#yue-tts-modal .ym-note { font-size: 11.5px; color: var(--yv-sub); line-height: 1.45; }'
  ].join('\n'));

  var NOVEL_SELECTORS = [
    '#chapter-c', '.chapter-c', '#chapter-content', '.chapter-content',
    '.reading-content', '#content-chapter', '.box-chap', '#vungdoc',
    '.truyen', '#story-content', '.novel-content'
  ];
  var JUNK_LINE_RE = /^(bạn đang đọc truyện tại|nguồn:|chúc bạn đọc truyện|quảng cáo|advertisement|comment|bình luận|chia sẻ bài viết|ảnh:|photo:)/i;

  function isVisible(el) {
    if (!el || el.nodeType !== 1) return false;
    var st = window.getComputedStyle(el);
    return st && st.display !== 'none' && st.visibility !== 'hidden';
  }

  function findContentRoot() {
    for (var i = 0; i < NOVEL_SELECTORS.length; i++) {
      var found = document.querySelector(NOVEL_SELECTORS[i]);
      if (found && (found.innerText || '').trim().length > 260) {
        return { el: found, isNovel: true };
      }
    }
    var bestArticle = null;
    var bestArticleLen = 350;
    var articles = document.querySelectorAll('article, [role="main"], main, .fck_detail');
    for (var a = 0; a < articles.length; a++) {
      var alen = (articles[a].innerText || '').trim().length;
      if (alen > bestArticleLen) {
        bestArticleLen = alen;
        bestArticle = articles[a];
      }
    }
    if (bestArticle) return { el: bestArticle, isNovel: false };

    var candidates = document.querySelectorAll('div, section');
    var best = null;
    var bestLen = 350;
    for (var j = 0; j < candidates.length; j++) {
      var c = candidates[j];
      if (c.closest('nav, header, footer, aside')) continue;
      var ps = c.querySelectorAll(':scope > p');
      if (ps.length < 3) continue;
      var sum = 0;
      for (var k = 0; k < ps.length; k++) sum += (ps[k].innerText || '').trim().length;
      if (sum > bestLen) {
        bestLen = sum;
        best = c;
      }
    }
    return best ? { el: best, isNovel: false } : null;
  }

  function splitSentences(text, targetLen) {
    var clean = text.replace(/\s+/g, ' ').trim();
    if (!clean) return [];
    if (clean.length <= targetLen) return [clean];
    var parts = clean.split(/(?<=[.!?\u2026;])\s+/);
    var out = [];
    var buf = '';
    for (var i = 0; i < parts.length; i++) {
      var p = parts[i].trim();
      if (!p) continue;
      if (buf && (buf.length + 1 + p.length) > targetLen) {
        out.push(buf);
        buf = p;
      } else {
        buf = buf ? (buf + ' ' + p) : p;
      }
    }
    if (buf) out.push(buf);
    return out;
  }

  function extractChunks(rootInfo) {
    if (!rootInfo || !rootInfo.el) return [];
    var root = rootInfo.el;
    var blocks = root.querySelectorAll('p, h1, h2, h3, li, blockquote');
    var chunks = [];
    var skipJunk = getSkipJunk();

    var targetLen = getEngineMode() === 'gemini' ? 520 : 260;

    if (blocks.length >= 3) {
      for (var i = 0; i < blocks.length; i++) {
        var b = blocks[i];
        if (!isVisible(b) || b.closest('nav, footer, .comment, .comments, .related, .ads, [class*="ad-"]')) continue;
        var txt = (b.innerText || '').trim();
        if (txt.length < 4 || (skipJunk && JUNK_LINE_RE.test(txt))) continue;
        var segs = splitSentences(txt, targetLen);
        for (var s = 0; s < segs.length; s++) chunks.push({ text: segs[s], el: b });
      }
    }
    if (chunks.length < 2) {
      var lines = (root.innerText || '').split(/\n+/);
      for (var l = 0; l < lines.length; l++) {
        var line = lines[l].trim();
        if (line.length < 4 || (skipJunk && JUNK_LINE_RE.test(line))) continue;
        var lSegs = splitSentences(line, targetLen);
        for (var ls = 0; ls < lSegs.length; ls++) chunks.push({ text: lSegs[ls], el: root });
      }
    }
    return chunks;
  }

  function clearHighlight() {
    if (state.activeEl) {
      state.activeEl.classList.remove('yue-tts-active');
      state.activeEl = null;
    }
  }

  function highlightChunk(chunk) {
    clearHighlight();
    if (!getHighlight() || !chunk || !chunk.el) return;
    chunk.el.classList.add('yue-tts-active');
    state.activeEl = chunk.el;
    try { chunk.el.scrollIntoView({ behavior: 'smooth', block: 'center' }); } catch (_) {}
  }

  function detectLang() {
    var lang = (document.documentElement.lang || '').trim();
    return lang || 'vi-VN';
  }

  function findNextChapterLink() {
    var selectors = ['a#next_chap', 'a.next_chap', 'a.btn-next', 'a[rel="next"]', '.next a'];
    for (var i = 0; i < selectors.length; i++) {
      var el = document.querySelector(selectors[i]);
      if (el && el.href && !el.classList.contains('disabled')) return el.href;
    }
    var links = document.querySelectorAll('a[href]');
    var nextRe = /^(chương\s*(sau|tiếp|kế)|tiếp\s*theo|next(\s*chapter)?|>>|›)$/i;
    for (var j = 0; j < links.length; j++) {
      var a = links[j];
      var t = (a.innerText || '').trim();
      if (nextRe.test(t) && a.href && a.href.indexOf('javascript:') !== 0) return a.href;
    }
    return null;
  }

  // Convert raw PCM16 mono 24kHz from Gemini TTS into playable WAV Blob
  function pcmBase64ToWavUrl(b64, sampleRate) {
    var bin = atob(b64);
    var pcmLen = bin.length;
    var buf = new ArrayBuffer(44 + pcmLen);
    var view = new DataView(buf);
    function wrStr(off, s) { for (var i = 0; i < s.length; i++) view.setUint8(off + i, s.charCodeAt(i)); }
    wrStr(0, 'RIFF');
    view.setUint32(4, 36 + pcmLen, true);
    wrStr(8, 'WAVEfmt ');
    view.setUint32(16, 16, true);
    view.setUint16(20, 1, true);
    view.setUint16(22, 1, true);
    view.setUint32(24, sampleRate, true);
    view.setUint32(28, sampleRate * 2, true);
    view.setUint16(32, 2, true);
    view.setUint16(34, 16, true);
    wrStr(36, 'data');
    view.setUint32(40, pcmLen, true);
    var bytes = new Uint8Array(buf, 44);
    for (var i = 0; i < pcmLen; i++) bytes[i] = bin.charCodeAt(i);
    return URL.createObjectURL(new Blob([buf], { type: 'audio/wav' }));
  }

  function stopAudioEl() {
    if (state.audioEl) {
      try { state.audioEl.pause(); } catch (_) {}
      state.audioEl.onended = null;
      state.audioEl.onerror = null;
      state.audioEl = null;
    }
    if (state.audioUrl) {
      try { URL.revokeObjectURL(state.audioUrl); } catch (_) {}
      state.audioUrl = null;
    }
  }

  function clearPrefetchCache() {
    for (var k in state.prefetchCache) {
      var u = state.prefetchCache[k];
      if (u && u.indexOf('blob:') === 0) {
        try { URL.revokeObjectURL(u); } catch (_) {}
      }
    }
    state.prefetchCache = Object.create(null);
  }

  function fetchGeminiAudioUrl(text, onOk, onErr, modelOverride) {
    var key = getGeminiKey().trim();
    if (!key) {
      onErr('Thiếu Gemini API Key');
      return;
    }
    var modelName = modelOverride || getGeminiModel();
    var voiceName = getGeminiVoice();
    var endpoint = 'https://generativelanguage.googleapis.com/v1beta/models/' + encodeURIComponent(modelName) + ':generateContent?key=' + encodeURIComponent(key);
    GM_xmlhttpRequest({
      method: 'POST',
      url: endpoint,
      headers: { 'Content-Type': 'application/json' },
      data: JSON.stringify({
        contents: [{ parts: [{ text: text }] }],
        generationConfig: {
          responseModalities: ['AUDIO'],
          speechConfig: { voiceConfig: { prebuiltVoiceConfig: { voiceName: voiceName } } }
        }
      }),
      onload: function (res) {
        try {
          if (res.status === 404 && !modelOverride && modelName !== 'gemini-3.8-flash-tts') {
            fetchGeminiAudioUrl(text, onOk, onErr, 'gemini-3.8-flash-tts');
            return;
          }
          if (res.status < 200 || res.status >= 300) {
            var errMsg = 'Gemini HTTP ' + res.status;
            try {
              var errJson = JSON.parse(res.responseText);
              if (errJson && errJson.error && errJson.error.message) errMsg = errJson.error.message;
            } catch (_) {}
            onErr(errMsg);
            return;
          }
          var json = JSON.parse(res.responseText);
          var part = json.candidates && json.candidates[0] && json.candidates[0].content && json.candidates[0].content.parts && json.candidates[0].content.parts[0];
          var inline = part && part.inlineData;
          if (!inline || !inline.data) {
            onErr('Không có dữ liệu âm thanh');
            return;
          }
          var mime = inline.mimeType || 'audio/L16;rate=24000';
          var rateMatch = /rate=(\d+)/.exec(mime);
          var sr = rateMatch ? parseInt(rateMatch[1], 10) : 24000;
          var url = mime.indexOf('wav') !== -1
            ? ('data:' + mime + ';base64,' + inline.data)
            : pcmBase64ToWavUrl(inline.data, sr);
          onOk(url);
        } catch (e) {
          onErr(String(e));
        }
      },
      onerror: function () { onErr('Lỗi kết nối Gemini API'); }
    });
  }

  function playGeminiAudioUrl(url, onDone, onErr) {
    stopAudioEl();
    if (url.indexOf('blob:') === 0) state.audioUrl = url;
    var audio = new Audio(url);
    audio.playbackRate = getRate();
    audio.onended = function () { onDone(); };
    audio.onerror = function () { onErr('Lỗi phát audio'); };
    state.audioEl = audio;
    audio.play().catch(function (e) { onErr(String(e)); });
  }

  function speakWithGemini(text, idx, onDone, onErr) {
    var cached = idx >= 0 ? state.prefetchCache[idx] : null;
    if (cached) {
      delete state.prefetchCache[idx];
      playGeminiAudioUrl(cached, onDone, onErr);
      return;
    }
    fetchGeminiAudioUrl(text, function (url) {
      playGeminiAudioUrl(url, onDone, onErr);
    }, onErr);
  }

  function prefetchNextGemini(nextIdx) {
    if (getEngineMode() !== 'gemini' || !getGeminiKey().trim()) return;
    if (nextIdx < 0 || nextIdx >= state.chunks.length) return;
    if (state.prefetchCache[nextIdx]) return;
    state.prefetchCache[nextIdx] = 'PENDING';
    fetchGeminiAudioUrl(state.chunks[nextIdx].text, function (url) {
      if (state.playing && state.prefetchCache[nextIdx] === 'PENDING') {
        state.prefetchCache[nextIdx] = url;
      } else if (url && url.indexOf('blob:') === 0) {
        try { URL.revokeObjectURL(url); } catch (_) {}
      }
    }, function () {
      delete state.prefetchCache[nextIdx];
    });
  }

  function speakTextUnified(text, idx, callbacks) {
    if (getEngineMode() === 'gemini' && getGeminiKey().trim()) {
      var cacheVal = idx >= 0 ? state.prefetchCache[idx] : null;
      if (cacheVal === 'PENDING') delete state.prefetchCache[idx];
      speakWithGemini(text, idx, callbacks.onDone, function (err) {
        if (callbacks.onGeminiFallback) callbacks.onGeminiFallback(err);
        GM_tts.speak(text, {
          rate: getRate(),
          pitch: getPitch(),
          lang: detectLang(),
          voice: getAndroidVoice(),
          onDone: callbacks.onDone,
          onMissingVoice: callbacks.onMissingVoice,
          onError: callbacks.onError
        });
      });
    } else {
      GM_tts.speak(text, {
        rate: getRate(),
        pitch: getPitch(),
        lang: detectLang(),
        voice: getAndroidVoice(),
        onDone: callbacks.onDone,
        onMissingVoice: callbacks.onMissingVoice,
        onError: callbacks.onError
      });
    }
  }

  function mkBtn(cls, label, onClick) {
    var b = document.createElement('button');
    b.type = 'button';
    if (cls) b.className = cls;
    b.textContent = label;
    b.addEventListener('click', onClick);
    return b;
  }

  function updatePlayerUi() {
    if (!state.playerEl) return;
    var prog = state.playerEl.querySelector('.yt-prog');
    var playBtn = state.playerEl.querySelector('.yt-main');
    var speedBtn = state.playerEl.querySelector('.yt-speed');
    if (prog) prog.textContent = (state.index + 1) + ' / ' + state.chunks.length;
    if (playBtn) playBtn.textContent = state.paused ? 'Tiếp tục' : 'Tạm dừng';
    if (speedBtn) speedBtn.textContent = getRate().toFixed(2).replace(/\.00$/, '.0') + 'x';
  }

  function ensurePlayerUi() {
    if (state.playerEl) {
      updatePlayerUi();
      return;
    }
    var box = document.createElement('div');
    box.id = 'yue-tts-player';
    var top = document.createElement('div');
    top.className = 'yt-top';
    var titleEl = document.createElement('span');
    titleEl.className = 'yt-title';
    titleEl.textContent = (document.title || 'Yue Voice').trim();
    var progEl = document.createElement('span');
    progEl.className = 'yt-prog';
    top.appendChild(titleEl);
    top.appendChild(progEl);

    var controls = document.createElement('div');
    controls.className = 'yt-controls';
    controls.appendChild(mkBtn('yt-prev', 'Lùi', function () {
      if (state.index > 0) speakAt(state.index - 1);
    }));
    controls.appendChild(mkBtn('yt-main', 'Tạm dừng', function () {
      if (state.paused) {
        state.paused = false;
        speakAt(state.index);
      } else {
        state.paused = true;
        GM_tts.stop();
        stopAudioEl();
        updatePlayerUi();
      }
    }));
    controls.appendChild(mkBtn('yt-next', 'Tới', function () {
      if (state.index + 1 < state.chunks.length) speakAt(state.index + 1);
    }));
    controls.appendChild(mkBtn('yt-speed', '1.0x', function () {
      var cur = getRate();
      var idx = 0;
      for (var i = 0; i < SPEEDS.length; i++) {
        if (Math.abs(SPEEDS[i] - cur) < 0.05) { idx = (i + 1) % SPEEDS.length; break; }
      }
      GM_setValue('tts_rate', String(SPEEDS[idx]));
      updatePlayerUi();
      if (!state.paused && state.playing) speakAt(state.index);
    }));
    controls.appendChild(mkBtn('yt-cfg', 'Cài đặt', openSettingsModal));
    controls.appendChild(mkBtn('yt-close', 'Đóng', stopReading));

    box.appendChild(top);
    box.appendChild(controls);
    document.body.appendChild(box);
    state.playerEl = box;
    updatePlayerUi();
  }

  function armSleepTimer() {
    if (state.sleepTimerId) {
      clearTimeout(state.sleepTimerId);
      state.sleepTimerId = null;
    }
    var mins = getSleepMinutes();
    if (mins > 0) {
      state.sleepTimerId = setTimeout(stopReading, mins * 60000);
    }
  }

  function speakAt(idx) {
    if (idx < 0 || idx >= state.chunks.length) {
      if (getAutoNext()) {
        var nextHref = findNextChapterLink();
        if (nextHref) {
          try { sessionStorage.setItem('yue_voice_autonext', String(Date.now())); } catch (_) {}
          stopReading();
          window.location.href = nextHref;
          return;
        }
      }
      stopReading();
      return;
    }
    state.playing = true;
    state.paused = false;
    state.index = idx;
    var chunk = state.chunks[idx];
    highlightChunk(chunk);
    ensurePlayerUi();

    speakTextUnified(chunk.text, idx, {
      onDone: function () {
        if (state.playing && !state.paused && state.index === idx) speakAt(idx + 1);
      },
      onMissingVoice: function () {
        if (!state.missingWarned) {
          state.missingWarned = true;
          if (confirm('Máy chưa có gói giọng tiếng Việt. Mở cài đặt giọng đọc Android ngay?')) {
            GM_tts.openVoiceSettings();
          }
        }
      },
      onError: function () {
        if (state.playing && !state.paused && state.index === idx) speakAt(idx + 1);
      }
    });
    prefetchNextGemini(idx + 1);
  }

  function startReading() {
    var rootInfo = findContentRoot();
    var chunks = extractChunks(rootInfo);
    if (!chunks.length) {
      alert('Không tìm thấy nội dung bài viết hoặc chương truyện để đọc trên trang này.');
      return;
    }
    state.chunks = chunks;
    armSleepTimer();
    speakAt(0);
  }

  function stopReading() {
    state.playing = false;
    state.paused = false;
    if (state.sleepTimerId) {
      clearTimeout(state.sleepTimerId);
      state.sleepTimerId = null;
    }
    clearHighlight();
    GM_tts.stop();
    stopAudioEl();
    clearPrefetchCache();
    if (state.playerEl && state.playerEl.parentNode) state.playerEl.parentNode.removeChild(state.playerEl);
    state.playerEl = null;
  }

  // ==================== PRO SETTINGS MODAL (TRUSTEDHTML-SAFE) ====================
  function el(tag, cls, text) {
    var node = document.createElement(tag);
    if (cls) node.className = cls;
    if (text !== undefined) node.textContent = text;
    return node;
  }

  function openSettingsModal() {
    if (state.settingsEl) return;

    var bg = el('div');
    bg.id = 'yue-tts-modal-bg';
    var modal = el('div');
    modal.id = 'yue-tts-modal';
    modal.appendChild(el('div', 'ym-handle'));

    // Header
    var head = el('div', 'ym-head');
    head.appendChild(el('span', 'ym-title', 'Tùy chỉnh Yue Voice (Nguyệt Sắc)'));
    var closeBtn = el('button', 'ym-btn-soft', 'Đóng');
    closeBtn.type = 'button';
    closeBtn.addEventListener('click', closeSettingsModal);
    head.appendChild(closeBtn);
    modal.appendChild(head);

    // 1. Engine Mode
    modal.appendChild(el('div', 'ym-sec', '1. Nguồn giọng đọc'));
    var engCard = el('div', 'ym-card');
    var seg = el('div', 'ym-seg');
    var btnAndroid = el('button', 'ym-pill' + (getEngineMode() === 'android' ? ' is-on' : ''), 'Android TTS (Miễn phí)');
    var btnGemini = el('button', 'ym-pill' + (getEngineMode() === 'gemini' ? ' is-on' : ''), 'Gemini AI (API Key)');
    btnAndroid.type = 'button';
    btnGemini.type = 'button';
    seg.appendChild(btnAndroid);
    seg.appendChild(btnGemini);
    engCard.appendChild(seg);

    // Android voice picker
    var androidBox = el('div');
    androidBox.style.display = getEngineMode() === 'android' ? 'flex' : 'none';
    androidBox.style.flexDirection = 'column';
    androidBox.style.gap = '8px';

    var voiceSelect = el('select');
    var defOpt = el('option', '', 'Mặc định theo ngôn ngữ trang (vi-VN)');
    defOpt.value = '';
    voiceSelect.appendChild(defOpt);
    voiceSelect.value = getAndroidVoice();
    voiceSelect.addEventListener('change', function () {
      GM_setValue('android_voice', voiceSelect.value);
    });
    androidBox.appendChild(voiceSelect);

    var androidNote = el('div', 'ym-note', 'Đang tải danh sách giọng trên máy...');
    androidBox.appendChild(androidNote);

    var sysVoiceBtn = el('button', 'ym-btn-soft', 'Tải thêm giọng tiếng Việt của Android');
    sysVoiceBtn.type = 'button';
    sysVoiceBtn.addEventListener('click', function () { GM_tts.openVoiceSettings(); });
    androidBox.appendChild(sysVoiceBtn);
    engCard.appendChild(androidBox);

    if (typeof GM_tts.getVoices === 'function') {
      GM_tts.getVoices(function (list) {
        var viList = [];
        var otherList = [];
        for (var i = 0; i < list.length; i++) {
          var v = list[i];
          if ((v.lang || '').toLowerCase().indexOf('vi') === 0) viList.push(v);
          else otherList.push(v);
        }
        var merged = viList.concat(otherList.slice(0, 20));
        for (var j = 0; j < merged.length; j++) {
          var mv = merged[j];
          var opt = el('option', '', (mv.lang || '') + ' — ' + mv.name + (mv.network ? ' (Mạng)' : ' (Offline)'));
          opt.value = mv.name;
          voiceSelect.appendChild(opt);
        }
        voiceSelect.value = getAndroidVoice();
        androidNote.textContent = viList.length
          ? ('Tìm thấy ' + viList.length + ' giọng tiếng Việt trên thiết bị.')
          : 'Chưa thấy giọng tiếng Việt offline — bấm nút dưới để tải từ Google TTS.';
      });
    }

    // Gemini AI BYOK box
    var geminiBox = el('div');
    geminiBox.style.display = getEngineMode() === 'gemini' ? 'flex' : 'none';
    geminiBox.style.flexDirection = 'column';
    geminiBox.style.gap = '8px';

    var keyRow = el('div', 'ym-row');
    var keyInput = el('input');
    keyInput.type = 'password';
    keyInput.placeholder = 'Dán Gemini API Key (AIza...)';
    keyInput.value = getGeminiKey();
    keyInput.addEventListener('input', function () {
      GM_setValue('gemini_api_key', keyInput.value.trim());
    });
    var eyeBtn = el('button', 'ym-btn-soft', 'Hiện');
    eyeBtn.type = 'button';
    eyeBtn.addEventListener('click', function () {
      var show = keyInput.type === 'password';
      keyInput.type = show ? 'text' : 'password';
      eyeBtn.textContent = show ? 'Ẩn' : 'Hiện';
    });
    keyRow.appendChild(keyInput);
    keyRow.appendChild(eyeBtn);
    geminiBox.appendChild(keyRow);

    var modRow = el('div', 'ym-row');
    var modSelect = el('select');
    function fillModelOptions(list) {
      while (modSelect.firstChild) modSelect.removeChild(modSelect.firstChild);
      for (var m = 0; m < list.length; m++) {
        var mOpt = el('option', '', 'Model: ' + list[m]);
        mOpt.value = list[m];
        modSelect.appendChild(mOpt);
      }
      var cur = getGeminiModel();
      if (list.indexOf(cur) !== -1) modSelect.value = cur;
      else if (list.length) {
        modSelect.value = list[0];
        GM_setValue('gemini_model', list[0]);
      }
    }
    fillModelOptions(GEMINI_MODELS);
    modSelect.addEventListener('change', function () {
      GM_setValue('gemini_model', modSelect.value);
    });
    var checkModBtn = el('button', 'ym-btn-soft', 'Kiểm tra');
    checkModBtn.type = 'button';
    checkModBtn.style.whiteSpace = 'nowrap';
    var gemStatusNote = el('div', 'ym-note', 'Key lưu cục bộ qua GM_setValue. Bấm "Kiểm tra" để lấy danh sách model TTS khả dụng từ API Key.');
    checkModBtn.addEventListener('click', function () {
      var k = keyInput.value.trim();
      if (!k) { gemStatusNote.textContent = 'Vui lòng nhập API Key trước khi kiểm tra.'; return; }
      checkModBtn.textContent = 'Đang tải...';
      GM_xmlhttpRequest({
        method: 'GET',
        url: 'https://generativelanguage.googleapis.com/v1beta/models?key=' + encodeURIComponent(k),
        onload: function (res) {
          checkModBtn.textContent = 'Kiểm tra';
          try {
            var data = JSON.parse(res.responseText);
            if (res.status < 200 || res.status >= 300) {
              gemStatusNote.textContent = 'Lỗi API: ' + (data && data.error ? data.error.message : ('HTTP ' + res.status));
              return;
            }
            var liveTts = [];
            var models = Array.isArray(data.models) ? data.models : [];
            for (var i = 0; i < models.length; i++) {
              var md = models[i];
              var id = String(md.name || '').replace(/^models\//, '');
              var methods = md.supportedGenerationMethods || [];
              if (id.toLowerCase().indexOf('tts') !== -1 && methods.indexOf('generateContent') !== -1) {
                liveTts.push(id);
              }
            }
            if (liveTts.length) {
              fillModelOptions(liveTts);
              gemStatusNote.textContent = 'Tìm thấy ' + liveTts.length + ' model TTS khả dụng: ' + liveTts.join(', ');
            } else {
              gemStatusNote.textContent = 'API Key hợp lệ nhưng không có model TTS nào trong ListModels.';
            }
          } catch (e) {
            gemStatusNote.textContent = 'Không đọc được danh sách model: ' + e;
          }
        },
        onerror: function () {
          checkModBtn.textContent = 'Kiểm tra';
          gemStatusNote.textContent = 'Lỗi kết nối tới generativelanguage.googleapis.com';
        }
      });
    });
    modRow.appendChild(modSelect);
    modRow.appendChild(checkModBtn);
    geminiBox.appendChild(modRow);

    var gemSelect = el('select');
    for (var g = 0; g < GEMINI_VOICES.length; g++) {
      var gOpt = el('option', '', 'Giọng Gemini: ' + GEMINI_VOICES[g]);
      gOpt.value = GEMINI_VOICES[g];
      gemSelect.appendChild(gOpt);
    }
    gemSelect.value = getGeminiVoice();
    gemSelect.addEventListener('change', function () {
      GM_setValue('gemini_voice', gemSelect.value);
    });
    geminiBox.appendChild(gemSelect);
    geminiBox.appendChild(gemStatusNote);
    engCard.appendChild(geminiBox);

    btnAndroid.addEventListener('click', function () {
      GM_setValue('tts_engine', 'android');
      btnAndroid.className = 'ym-pill is-on';
      btnGemini.className = 'ym-pill';
      androidBox.style.display = 'flex';
      geminiBox.style.display = 'none';
    });
    btnGemini.addEventListener('click', function () {
      GM_setValue('tts_engine', 'gemini');
      btnGemini.className = 'ym-pill is-on';
      btnAndroid.className = 'ym-pill';
      geminiBox.style.display = 'flex';
      androidBox.style.display = 'none';
    });

    var testBtn = el('button', 'ym-btn', 'Nghe thử giọng hiện tại');
    testBtn.type = 'button';
    testBtn.addEventListener('click', function () {
      testBtn.textContent = 'Đang phát thử...';
      speakTextUnified('Xin chào, đây là giọng đọc của trình duyệt Yue — Nguyệt Sắc.', -1, {
        onDone: function () { testBtn.textContent = 'Nghe thử giọng hiện tại'; },
        onError: function (e) { testBtn.textContent = 'Lỗi: ' + e; },
        onGeminiFallback: function (err) { alert('Gemini lỗi (' + err + '), chuyển sang đọc thử bằng Android TTS.'); }
      });
    });
    engCard.appendChild(testBtn);
    modal.appendChild(engCard);

    // 2. Speed & Pitch
    modal.appendChild(el('div', 'ym-sec', '2. Tốc độ & Cao độ'));
    var tuneCard = el('div', 'ym-card');

    function addSlider(labelTxt, min, max, step, curVal, suffix, onSave) {
      var r = el('div', 'ym-row');
      var lbl = el('span', '', labelTxt);
      var valSpan = el('strong', '', curVal.toFixed(2) + suffix);
      r.appendChild(lbl);
      r.appendChild(valSpan);
      tuneCard.appendChild(r);
      var inp = el('input');
      inp.type = 'range';
      inp.min = String(min);
      inp.max = String(max);
      inp.step = String(step);
      inp.value = String(curVal);
      inp.addEventListener('input', function () {
        var v = parseFloat(inp.value);
        valSpan.textContent = v.toFixed(2) + suffix;
        onSave(String(v));
        if (state.playerEl) updatePlayerUi();
      });
      tuneCard.appendChild(inp);
    }

    addSlider('Tốc độ đọc', 0.6, 2.2, 0.05, getRate(), 'x', function (v) { GM_setValue('tts_rate', v); });
    addSlider('Cao độ giọng (Android TTS)', 0.6, 1.6, 0.05, getPitch(), '', function (v) { GM_setValue('tts_pitch', v); });
    modal.appendChild(tuneCard);

    // 3. Behavior Switches & Sleep Timer
    modal.appendChild(el('div', 'ym-sec', '3. Tiện ích đọc & Hẹn giờ'));
    var optCard = el('div', 'ym-card');

    function addSwitch(title, checked, onChange) {
      var row = el('label', 'ym-row');
      row.appendChild(el('span', '', title));
      var cb = el('input', 'ym-switch');
      cb.type = 'checkbox';
      cb.checked = checked;
      cb.addEventListener('change', function () { onChange(cb.checked); });
      row.appendChild(cb);
      optCard.appendChild(row);
    }

    addSwitch('Tự động chuyển chương tiếp theo', getAutoNext(), function (v) { GM_setValue('auto_next_chapter', v); });
    addSwitch('Tô sáng & cuộn theo đoạn đang đọc', getHighlight(), function (v) { GM_setValue('highlight_paragraph', v); });
    addSwitch('Hiện nút tai nghe nổi trên trang', getShowFab(), function (v) {
      GM_setValue('show_fab_button', v);
      if (state.fabEl) state.fabEl.style.display = v ? 'flex' : 'none';
    });
    addSwitch('Bỏ qua dòng chú thích / quảng cáo rác', getSkipJunk(), function (v) { GM_setValue('skip_junk_lines', v); });

    var sleepRow = el('div', 'ym-row');
    sleepRow.appendChild(el('span', '', 'Hẹn giờ tự tắt'));
    var sleepSel = el('select');
    sleepSel.style.width = 'auto';
    [0, 15, 30, 45, 60].forEach(function (m) {
      var o = el('option', '', m === 0 ? 'Không hẹn giờ' : (m + ' phút'));
      o.value = String(m);
      sleepSel.appendChild(o);
    });
    sleepSel.value = String(getSleepMinutes());
    sleepSel.addEventListener('change', function () {
      GM_setValue('sleep_minutes', sleepSel.value);
      if (state.playing) armSleepTimer();
    });
    sleepRow.appendChild(sleepSel);
    optCard.appendChild(sleepRow);
    modal.appendChild(optCard);

    bg.appendChild(modal);
    bg.addEventListener('click', function (e) { if (e.target === bg) closeSettingsModal(); });
    document.body.appendChild(bg);
    state.settingsEl = bg;
  }

  function closeSettingsModal() {
    if (state.settingsEl && state.settingsEl.parentNode) {
      state.settingsEl.parentNode.removeChild(state.settingsEl);
    }
    state.settingsEl = null;
  }

  // Register menu commands for Yue's toolbar extension sheet
  GM_registerMenuCommand('Đọc trang này ngay', startReading);
  GM_registerMenuCommand('Cài đặt giọng & Tùy chỉnh', openSettingsModal);
  GM_registerMenuCommand('Dừng đọc', stopReading);

  // Seed default preferences immediately so Yue's toolbar custom sheet always detects them
  getEngineMode();
  getRate();
  getPitch();
  getAutoNext();
  getHighlight();
  getShowFab();

  // Show discreet headphone SVG button only on readable pages
  var detected = findContentRoot();
  if (detected && getShowFab()) {
    var fab = document.createElement('button');
    fab.id = 'yue-tts-fab';
    fab.type = 'button';
    fab.setAttribute('aria-label', 'Đọc trang này');
    var svgNs = 'http://www.w3.org/2000/svg';
    var svg = document.createElementNS(svgNs, 'svg');
    svg.setAttribute('width', '20');
    svg.setAttribute('height', '20');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '2');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    var p1 = document.createElementNS(svgNs, 'path');
    p1.setAttribute('d', 'M3 18v-6a9 9 0 0 1 18 0v6');
    var p2 = document.createElementNS(svgNs, 'path');
    p2.setAttribute('d', 'M21 19a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3zM3 19a2 2 0 0 0 2 2h1a2 2 0 0 0 2-2v-3a2 2 0 0 0-2-2H3z');
    svg.appendChild(p1);
    svg.appendChild(p2);
    fab.appendChild(svg);
    fab.addEventListener('click', function () {
      if (state.playing) stopReading();
      else startReading();
    });
    document.body.appendChild(fab);
    state.fabEl = fab;
  }

  try {
    var ts = Number(sessionStorage.getItem('yue_voice_autonext') || 0);
    if (ts && (Date.now() - ts) < 20000) {
      sessionStorage.removeItem('yue_voice_autonext');
      setTimeout(startReading, 600);
    }
  } catch (_) {}
})();
