// ==UserScript==
// @name         Yue Voice — Đọc truyện và báo
// @namespace    https://doccosau.github.io/Yue-Browser/
// @version      1.3.3
// @description  Đọc to truyện chữ và bài báo trên mọi trang web. Dùng giọng đọc có sẵn trên máy, hoặc giọng Microsoft Hoài My, Nam Minh khi nhập key Azure Speech của riêng bạn (gói F0 miễn phí 500.000 ký tự mỗi tháng). Tự sang chương mới, hẹn giờ tắt và tô sáng đoạn đang đọc.
// @author       Yue Browser Official Team
// @icon         data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAGAAAABgCAYAAADimHc4AAABpUlEQVR42u3d0VFCMRBGYcnQhEVIYfIilfhkYzZhGdiAM1yEZP/cfOeZgd092SyBMBze3j+uLyijKQEBBIAAAkAAASCAABBAAAggAAQQAAIIAAEEgAAC0IfjTMF+f31ufuzpfJkip0PytZR7Cj6rkEgBzyx8uogoAT0LnyoiQsDIwqeJaCsXP+H128rJJ8RRsgU9kvCWLaP3808t4D/FeaQoo18vWkD1QSrxIBf5UUSv5BMPY8M6YMvqG1mglHjaisUfMcxjBCQWP0lC+Qyo3pd3fRK+tXpShuKtOHp2wVTfB2yU/vNHgV9T422rr/7qLmiJya40D1rF6p94e1vjJLwSbYU2T45PB+ytA/a6//fK75je3hXv60/ny7CFZAtaaQjPsj2NjLPtObkZ4msVwadKqIi/Va2cNAlV8RvCq52EQQABIIAAEEAACCCAABBAAAggACXEX85NvlirAwgAAWaAmRHRAffeepvtBxq94m8VScz+A41nxt9GJzH79fRnx3/wV4beBREAAggAAQSAAAJAAAEggAAQQAAIIAAEEAACCEAffgFNXZ5Ngy12ZwAAAABJRU5ErkJggg==
// @match        https://*/*
// @match        http://*/*
// @run-at       document-idle
// @noframes
// @grant        GM_tts
// @grant        GM_getValue
// @grant        GM_setValue
// @grant        GM_deleteValue
// @grant        GM_registerMenuCommand
// @grant        GM_addStyle
// @grant        GM_xmlhttpRequest
// @grant        GM_openInTab
// @connect      tts.speech.microsoft.com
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

  function clamp(v, lo, hi) { return Math.min(hi, Math.max(lo, v)); }

  // ─────────────────────────────────────────────────────────────────────────
  // Settings (also editable in Yue's Extension Custom Settings sheet)
  // ─────────────────────────────────────────────────────────────────────────

  var AZURE_VOICES = [
    { id: 'vi-VN-HoaiMyNeural', name: 'Hoài My', sub: 'Giọng nữ', lang: 'vi-VN' },
    { id: 'vi-VN-NamMinhNeural', name: 'Nam Minh', sub: 'Giọng nam', lang: 'vi-VN' }
  ];
  var AZURE_REGIONS = [
    { id: 'southeastasia', name: 'Southeast Asia (Singapore)' },
    { id: 'eastasia', name: 'East Asia (Hồng Kông)' },
    { id: 'japaneast', name: 'Japan East' },
    { id: 'koreacentral', name: 'Korea Central' },
    { id: 'australiaeast', name: 'Australia East' },
    { id: 'centralindia', name: 'Central India' },
    { id: 'eastus', name: 'East US' },
    { id: 'westus2', name: 'West US 2' },
    { id: 'westeurope', name: 'West Europe' },
    { id: 'northeurope', name: 'North Europe' }
  ];
  var AZURE_PORTAL_URL = 'https://portal.azure.com/#create/Microsoft.CognitiveServicesSpeechServices';
  var SPEEDS = [1.0, 1.25, 1.5, 1.75, 2.0];

  function getRate() {
    var r = parseFloat(initPref('tts_rate', '1.0'));
    return isFinite(r) ? clamp(r, 0.6, 2.2) : 1.0;
  }
  function getPitch() {
    var p = parseFloat(initPref('tts_pitch', '1.0'));
    return isFinite(p) ? clamp(p, 0.6, 1.6) : 1.0;
  }
  function getEngine() {
    var e = String(initPref('voice_engine', 'android'));
    return e === 'azure' ? 'azure' : 'android';
  }
  function getAndroidVoice() { return String(initPref('android_voice', '')); }
  // The key is trimmed once when saved; reading it avoids String.prototype methods a page could hook.
  function getAzureKey() { return String(initPref('azure_key', '')); }
  function saveAzureKey(raw) {
    GM_setValue('azure_key', String(raw || '').trim());
    state.azureBlocked = '';
    sheetState.keyStatus = null;
    sheetState.keyEditing = false;
    clearAzureCache();
  }
  function getAzureRegion() {
    var r = String(initPref('azure_region', 'southeastasia')).trim().toLowerCase();
    return /^[a-z0-9]+$/.test(r) ? r : 'southeastasia';
  }
  function getAzureVoice() {
    var v = String(initPref('azure_voice', AZURE_VOICES[0].id));
    for (var i = 0; i < AZURE_VOICES.length; i++) if (AZURE_VOICES[i].id === v) return AZURE_VOICES[i];
    return AZURE_VOICES[0];
  }
  function getAutoNext() { return !!initPref('auto_next_chapter', true); }
  function getHighlight() { return !!initPref('highlight_paragraph', true); }
  function getShowFab() { return !!initPref('show_fab_button', true); }
  function getSkipJunk() { return !!initPref('skip_junk_lines', true); }
  function getSleepMinutes() {
    var m = parseInt(initPref('sleep_minutes', '0'), 10);
    return isFinite(m) && m >= 0 ? m : 0;
  }

  function azureActive() {
    return getEngine() === 'azure' && !!getAzureKey() && !state.azureBlocked;
  }

  // Azure F0 allows ~20 requests/minute: send longer chunks to it.
  function chunkTargetLen() {
    return azureActive() ? 600 : 260;
  }

  var state = {
    playing: false,
    paused: false,
    chunks: [],
    index: 0,
    activeEl: null,
    sleepTimerId: null,
    missingWarned: false,
    // Azure playback
    audio: null,
    audioIdx: -1,
    cache: Object.create(null), // idx -> { sig, status: 'loading'|'ready'|'error', url, waiters: [] }
    azureBlocked: '',           // reason when the key is rejected; falls back to Android for this page
    notice: ''
  };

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

    var targetLen = chunkTargetLen();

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


  // ─────────────────────────────────────────────────────────────────────────
  // Microsoft Azure Speech (official REST API, user's own free F0 key)
  // ─────────────────────────────────────────────────────────────────────────

  function xmlEscape(s) {
    return String(s).replace(/[<>&'"]/g, function (c) {
      return { '<': '&lt;', '>': '&gt;', '&': '&amp;', "'": '&apos;', '"': '&quot;' }[c];
    });
  }

  function pct(v) {
    var n = Math.round(v);
    return (n >= 0 ? '+' : '') + n + '%';
  }

  function azureSignature() {
    return [getAzureRegion(), getAzureVoice().id, getRate().toFixed(2), getPitch().toFixed(2)].join('|');
  }

  function buildSsml(text) {
    var v = getAzureVoice();
    return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='" + v.lang + "'>" +
      "<voice name='" + v.id + "'>" +
      "<prosody rate='" + pct((getRate() - 1) * 100) + "' pitch='" + pct((getPitch() - 1) * 50) + "'>" +
      xmlEscape(text) +
      '</prosody></voice></speak>';
  }

  function azureErrorText(status) {
    if (status === 401 || status === 403) return 'Key Azure không đúng, hoặc không khớp vùng đã chọn';
    if (status === 429) return 'Azure báo vượt giới hạn (gói miễn phí: khoảng 20 lượt mỗi phút và 0,5 triệu ký tự mỗi tháng)';
    if (status === 400) return 'Azure không đọc được đoạn văn này';
    if (status >= 500) return 'Máy chủ Azure đang lỗi (' + status + ')';
    if (status === 0) return 'Không kết nối được tới Azure';
    return 'Azure lỗi ' + status;
  }

  // onOk(blobUrl) | onErr({ status, text, fatal })
  function azureSynthesize(text, onOk, onErr, attempt) {
    attempt = attempt || 0;
    GM_xmlhttpRequest({
      method: 'POST',
      url: 'https://' + getAzureRegion() + '.tts.speech.microsoft.com/cognitiveservices/v1',
      headers: {
        'Ocp-Apim-Subscription-Key': getAzureKey(),
        'Content-Type': 'application/ssml+xml',
        'X-Microsoft-OutputFormat': 'audio-24khz-48kbitrate-mono-mp3',
        'User-Agent': 'YueVoice'
      },
      data: buildSsml(text),
      responseType: 'arraybuffer',
      timeout: 25000,
      onload: function (res) {
        if (res.status >= 200 && res.status < 300 && res.response && res.response.byteLength > 0) {
          onOk(URL.createObjectURL(new Blob([res.response], { type: 'audio/mpeg' })));
          return;
        }
        if (res.status === 429 && attempt < 2) {
          setTimeout(function () { azureSynthesize(text, onOk, onErr, attempt + 1); }, 3500 * (attempt + 1));
          return;
        }
        onErr({ status: res.status, text: azureErrorText(res.status), fatal: res.status === 401 || res.status === 403 });
      },
      onerror: function () { onErr({ status: 0, text: azureErrorText(0), fatal: false }); },
      ontimeout: function () { onErr({ status: 0, text: 'Azure phản hồi quá lâu', fatal: false }); }
    });
  }

  function revokeEntry(entry) {
    if (entry && entry.url) {
      try { URL.revokeObjectURL(entry.url); } catch (_) {}
      entry.url = null;
    }
  }

  function clearAzureCache() {
    for (var k in state.cache) revokeEntry(state.cache[k]);
    state.cache = Object.create(null);
  }

  function requestChunkAudio(idx) {
    var sig = azureSignature();
    var entry = state.cache[idx];
    if (entry && entry.sig === sig && entry.status !== 'error') return entry;
    if (entry) revokeEntry(entry);
    entry = { sig: sig, status: 'loading', url: null, err: null, waiters: [] };
    state.cache[idx] = entry;
    azureSynthesize(state.chunks[idx].text, function (url) {
      if (state.cache[idx] !== entry) { try { URL.revokeObjectURL(url); } catch (_) {} return; }
      entry.status = 'ready';
      entry.url = url;
      flushWaiters(entry);
    }, function (err) {
      if (state.cache[idx] !== entry) return;
      entry.status = 'error';
      entry.err = err;
      flushWaiters(entry);
    });
    return entry;
  }

  function flushWaiters(entry) {
    var list = entry.waiters;
    entry.waiters = [];
    for (var i = 0; i < list.length; i++) { try { list[i](entry); } catch (_) {} }
  }

  function prefetchAzure(idx) {
    if (!azureActive() || idx < 0 || idx >= state.chunks.length) return;
    requestChunkAudio(idx);
    // drop audio that is no longer needed
    for (var k in state.cache) {
      var n = Number(k);
      if (n < state.index - 1 || n > state.index + 2) {
        revokeEntry(state.cache[k]);
        delete state.cache[k];
      }
    }
  }

  function stopAudio() {
    if (state.audio) {
      try { state.audio.pause(); } catch (_) {}
      state.audio.onended = null;
      state.audio.onerror = null;
      try { state.audio.removeAttribute('src'); state.audio.load(); } catch (_) {}
    }
    state.audioIdx = -1;
  }

  function playUrl(url, idx, callbacks) {
    if (!state.audio) state.audio = new Audio();
    var a = state.audio;
    stopAudio();
    a.onended = function () { if (state.audioIdx === idx) callbacks.onDone(); };
    a.onerror = function () { if (state.audioIdx === idx) callbacks.onFail({ text: 'Không phát được âm thanh Azure', fatal: false }); };
    a.src = url;
    a.playbackRate = 1;
    state.audioIdx = idx;
    var p = a.play();
    if (p && p.catch) p.catch(function () { if (state.audioIdx === idx) callbacks.onFail({ text: 'Trình duyệt chặn tự phát âm thanh', fatal: false }); });
  }

  function speakAndroid(text, callbacks) {
    GM_tts.speak(text, {
      rate: getRate(),
      pitch: getPitch(),
      lang: detectLang(),
      voice: getAndroidVoice(),
      onStart: callbacks.onStart,
      onDone: callbacks.onDone,
      onMissingVoice: callbacks.onMissingVoice,
      onError: callbacks.onError
    });
  }

  function setNotice(text) {
    state.notice = text || '';
    renderPlayer();
  }

  // Speak chunk idx with the chosen engine; Azure failures fall back to the device voice for that chunk.
  function speakChunk(idx, callbacks) {
    var text = state.chunks[idx].text;
    if (!azureActive()) {
      speakAndroid(text, callbacks);
      return;
    }
    var entry = requestChunkAudio(idx);
    var handle = function (e) {
      if (!state.playing || state.paused || state.index !== idx) return;
      if (e.status === 'ready') {
        playUrl(e.url, idx, {
          onDone: callbacks.onDone,
          onFail: function (err) { fallback(err); }
        });
        prefetchAzure(idx + 1);
      } else {
        fallback(e.err || { text: 'Azure lỗi', fatal: false });
      }
    };
    function fallback(err) {
      if (err && err.fatal) {
        state.azureBlocked = err.text;
        clearAzureCache();
      }
      setNotice(err.text + '. Đang đọc tạm bằng giọng của máy.');
      speakAndroid(text, callbacks);
    }
    if (entry.status === 'loading') entry.waiters.push(handle);
    else handle(entry);
  }

  // ─────────────────────────────────────────────────────────────────────────
  // Reading flow
  // ─────────────────────────────────────────────────────────────────────────

  function armSleepTimer() {
    if (state.sleepTimerId) {
      clearTimeout(state.sleepTimerId);
      state.sleepTimerId = null;
    }
    var mins = getSleepMinutes();
    if (mins > 0) state.sleepTimerId = setTimeout(stopReading, mins * 60000);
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
    GM_tts.stop();
    stopAudio();
    state.playing = true;
    state.paused = false;
    state.index = idx;
    highlightChunk(state.chunks[idx]);
    renderPlayer();
    publishSession();

    speakChunk(idx, {
      onDone: function () {
        if (state.playing && !state.paused && state.index === idx) speakAt(idx + 1);
      },
      onMissingVoice: function () {
        if (!state.missingWarned) {
          state.missingWarned = true;
          setNotice('Máy chưa có giọng tiếng Việt. Mở Cài đặt giọng đọc để tải hoặc đổi bộ đọc.');
        }
      },
      onError: function () {
        if (state.playing && !state.paused && state.index === idx) speakAt(idx + 1);
      }
    });
  }

  // System media controls / status bar island (Magic Capsule, HyperIsland, Now Bar, Fluid Cloud,
  // Origin Island, lock screen, Bluetooth). Older Yue builds lack these GM_tts methods: skip quietly.
  function publishSession() {
    if (typeof GM_tts.setSession !== 'function' || !state.playing) return;
    GM_tts.setSession({
      title: (document.title || location.hostname || 'Yue Voice').trim(),
      index: state.index,
      total: state.chunks.length,
      playing: !state.paused
    });
  }

  function endSession() {
    if (typeof GM_tts.endSession === 'function') GM_tts.endSession();
  }

  function onRemoteControl(action, value) {
    if (!state.playing) return;
    if (action === 'toggle') togglePause();
    else if (action === 'play') { if (state.paused) togglePause(); }
    else if (action === 'pause') { if (!state.paused) togglePause(); }
    else if (action === 'next') { if (state.index + 1 < state.chunks.length) speakAt(state.index + 1); }
    else if (action === 'prev') speakAt(Math.max(0, state.index - 1));
    else if (action === 'seek') speakAt(Math.max(0, Math.min(state.chunks.length - 1, value | 0)));
    else if (action === 'stop') stopReading();
  }

  if (typeof GM_tts.onControl === 'function') GM_tts.onControl(onRemoteControl);

  function togglePause() {
    if (!state.playing) return;
    if (state.paused) {
      state.paused = false;
      if (state.audio && state.audioIdx === state.index && state.audio.src) {
        var p = state.audio.play();
        if (p && p.catch) p.catch(function () { speakAt(state.index); });
        renderPlayer();
        publishSession();
      } else {
        speakAt(state.index);
      }
    } else {
      state.paused = true;
      GM_tts.stop();
      if (state.audio) { try { state.audio.pause(); } catch (_) {} }
      renderPlayer();
      publishSession();
    }
  }

  function startReading() {
    var rootInfo = findContentRoot();
    var chunks = extractChunks(rootInfo);
    if (!chunks.length) {
      toast('Không tìm thấy nội dung bài viết hoặc chương truyện để đọc trên trang này.');
      return;
    }
    clearAzureCache();
    state.chunks = chunks;
    state.notice = '';
    armSleepTimer();
    speakAt(0);
  }

  function stopReading() {
    if (state.playing) endSession();
    state.playing = false;
    state.paused = false;
    if (state.sleepTimerId) {
      clearTimeout(state.sleepTimerId);
      state.sleepTimerId = null;
    }
    clearHighlight();
    GM_tts.stop();
    stopAudio();
    clearAzureCache();
    state.notice = '';
    renderPlayer();
  }

  function restartCurrent() {
    clearAzureCache();
    if (state.playing && !state.paused) speakAt(state.index);
  }

  // ─────────────────────────────────────────────────────────────────────────
  // Yue design tokens (vn.tp.yue.ui.YueTheme) — live palette from GM_info.yueTheme,
  // otherwise Yue's default "Theo hệ thống" palettes with the Thiên Thanh accent.
  // ─────────────────────────────────────────────────────────────────────────

  var YUE_FALLBACK = {
    followSystem: true,
    light: { bg: '#F4F6F8', surface: '#FFFFFF', pillBg: '#ECEFF2', divider: '#E2E6EB', textPrimary: '#1A1D21', textSecondary: '#636B75', accent: '#1A6E7A', accentSoft: '#E2F2F4', danger: '#D93025', isDark: false },
    dark: { bg: '#141619', surface: '#20242A', pillBg: '#292E36', divider: '#333942', textPrimary: '#EDF0F4', textSecondary: '#9AA3AE', accent: '#7BD1D8', accentSoft: '#173A3F', danger: '#F28B82', isDark: true }
  };
  var HEX_RE = /^#[0-9a-fA-F]{6}$/;
  var TOKEN_KEYS = ['bg', 'surface', 'pillBg', 'divider', 'textPrimary', 'textSecondary', 'accent', 'accentSoft'];

  function validPalette(p) {
    if (!p || typeof p !== 'object') return false;
    for (var i = 0; i < TOKEN_KEYS.length; i++) if (!HEX_RE.test(String(p[TOKEN_KEYS[i]] || ''))) return false;
    return true;
  }

  var themeSrc = (function () {
    var t = null;
    try { t = GM_info && GM_info.yueTheme; } catch (_) {}
    return t && validPalette(t.light) && validPalette(t.dark) ? t : YUE_FALLBACK;
  })();
  var darkMq = window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null;

  function currentPalette() {
    if (themeSrc.followSystem) return darkMq && darkMq.matches ? themeSrc.dark : themeSrc.light;
    return themeSrc.active === 'dark' ? themeSrc.dark : themeSrc.light;
  }

  function hexRgb(hex) {
    var n = parseInt(hex.slice(1), 16);
    return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
  }
  function rgba(hex, alpha255) {
    var c = hexRgb(hex);
    return 'rgba(' + c[0] + ',' + c[1] + ',' + c[2] + ',' + (alpha255 / 255).toFixed(3) + ')';
  }
  function contrastOn(hex) {
    var c = hexRgb(hex);
    return (0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]) / 255 >= 0.54 ? '#11161C' : '#FFFFFF';
  }

  function paletteVars(p) {
    var dark = p.isDark === true || p.isDark === 'true';
    var danger = HEX_RE.test(String(p.danger || '')) ? p.danger : (dark ? '#F28B82' : '#D93025');
    return [
      '--y-bg:' + p.bg, '--y-surface:' + p.surface, '--y-pill:' + p.pillBg, '--y-divider:' + p.divider,
      '--y-text:' + p.textPrimary, '--y-sub:' + p.textSecondary, '--y-accent:' + p.accent, '--y-accent-soft:' + p.accentSoft,
      '--y-on-accent:' + contrastOn(p.accent), '--y-danger:' + danger,
      '--y-sw-track-on:' + rgba(p.accent, 118),
      '--y-sw-thumb-off:' + (dark ? '#D4DBE4' : '#FFFFFF'),
      '--y-sw-track-off:' + rgba(p.textSecondary, dark ? 82 : 68),
      '--y-sheet-border:' + (dark ? p.divider : 'transparent'),
      '--y-ripple:' + (dark ? 'rgba(255,255,255,0.15)' : 'rgba(0,0,0,0.086)')
    ].join(';');
  }

  var CSS = [
    ':host { all: initial; }',
    '* { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }',
    '.root { font-family: Roboto, "Google Sans", "Noto Sans", system-ui, sans-serif; color: var(--y-text); font-size: 13.5px; line-height: 1.35; -webkit-font-smoothing: antialiased; }',
    'button { font: inherit; }',
    // Floating entry button
    '.fab { position: fixed; right: 16px; bottom: 86px; z-index: 2147483640; width: 46px; height: 46px; border-radius: 16px; background: var(--y-surface); color: var(--y-accent); border: 0.8px solid var(--y-divider); box-shadow: 0 6px 18px rgba(0,0,0,0.18); display: flex; align-items: center; justify-content: center; cursor: pointer; padding: 0; }',
    // Player bar
    '.player { position: fixed; left: 10px; right: 10px; bottom: 10px; z-index: 2147483644; max-width: 520px; margin: 0 auto; background: var(--y-surface); border: 0.8px solid var(--y-sheet-border); border-radius: 20px; box-shadow: 0 10px 28px rgba(0,0,0,0.22); padding: 12px 12px 10px 14px; animation: y-rise 0.22s cubic-bezier(0.2, 0.8, 0.2, 1); }',
    '.p-top { display: flex; align-items: center; gap: 10px; }',
    '.p-ic { width: 36px; height: 36px; border-radius: 11px; background: var(--y-accent-soft); color: var(--y-accent); display: flex; align-items: center; justify-content: center; flex-shrink: 0; }',
    '.p-tx { flex: 1; min-width: 0; }',
    '.p-title { font-size: 13.5px; font-weight: 500; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }',
    '.p-sub { font-size: 11.5px; color: var(--y-sub); font-variant-numeric: tabular-nums; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }',
    '.p-notice { margin-top: 8px; font-size: 11.5px; line-height: 1.4; color: var(--y-sub); background: var(--y-pill); border-radius: 12px; padding: 7px 10px; }',
    '.p-ctl { display: flex; align-items: center; gap: 6px; margin-top: 10px; }',
    '.ib { width: 40px; height: 40px; flex-shrink: 0; border: none; border-radius: 12px; background: var(--y-pill); color: var(--y-text); display: flex; align-items: center; justify-content: center; cursor: pointer; padding: 0; }',
    '.ib:active, .btn:active, .tile:active { background-image: linear-gradient(var(--y-ripple), var(--y-ripple)); }',
    '.ib.main { flex: 1; width: auto; background: var(--y-accent); color: var(--y-on-accent); }',
    '.ib.speed { width: auto; padding: 0 10px; font-size: 12.5px; font-weight: 500; font-variant-numeric: tabular-nums; }',
    '.ib.ghost { background: transparent; color: var(--y-sub); width: 32px; height: 32px; }',
    // Sheet (createBottomDialog)
    '.scrim { position: fixed; inset: 0; z-index: 2147483647; background: rgba(0,0,0,0.48); display: flex; align-items: flex-end; justify-content: center; padding: 0 10px 10px; animation: y-fade 0.18s ease-out; }',
    '.sheet { width: 100%; max-width: 520px; max-height: 80vh; display: flex; flex-direction: column; background: var(--y-surface); border: 0.8px solid var(--y-sheet-border); border-radius: 24px; box-shadow: 0 10px 28px rgba(0,0,0,0.22); padding: 10px 0 12px; overflow: hidden; animation: y-rise 0.22s cubic-bezier(0.2, 0.8, 0.2, 1); }',
    '.handle { width: 36px; height: 4px; border-radius: 3px; background: var(--y-divider); margin: 0 auto 10px; flex-shrink: 0; }',
    '.scroll { overflow-y: auto; padding: 0 16px 4px; overscroll-behavior: contain; }',
    '@keyframes y-fade { from { opacity: 0; } to { opacity: 1; } }',
    '@keyframes y-rise { from { transform: translateY(24px); opacity: 0.6; } to { transform: none; opacity: 1; } }',
    '.head { display: flex; align-items: center; gap: 10px; padding-bottom: 12px; }',
    '.head-ic { width: 36px; height: 36px; border-radius: 11px; background: var(--y-accent-soft); color: var(--y-accent); display: flex; align-items: center; justify-content: center; flex-shrink: 0; }',
    '.head-tx { flex: 1; min-width: 0; }',
    '.title { font-size: 15.5px; font-weight: 500; }',
    '.subtitle { font-size: 11.5px; color: var(--y-sub); margin-top: 1px; }',
    '.sec { font-size: 12px; font-weight: 500; color: var(--y-sub); padding: 6px 0 6px; }',
    '.box { background: var(--y-pill); border-radius: 16px; padding: 10px 12px 10px 14px; margin-bottom: 8px; }',
    '.note { font-size: 11.5px; color: var(--y-sub); line-height: 1.45; }',
    '.note.err { color: var(--y-danger); }',
    '.note.ok { color: var(--y-accent); }',
    '.row { display: flex; align-items: center; justify-content: space-between; gap: 12px; min-height: 34px; }',
    '.row + .row { margin-top: 4px; }',
    '.row-label { font-size: 13.5px; font-weight: 500; }',
    '.row-val { font-size: 12px; color: var(--y-sub); text-align: right; }',
    '.stack > * + * { margin-top: 8px; }',
    // Choice tiles
    '.grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin-bottom: 8px; }',
    '.tile { position: relative; text-align: left; border: none; background: var(--y-pill); color: var(--y-text); border-radius: 16px; padding: 10px 12px; cursor: pointer; overflow: hidden; }',
    '.box .tile { background: var(--y-surface); }',
    '.tile.is-on, .box .tile.is-on { background: var(--y-accent-soft); }',
    '.tile .tn { display: block; font-size: 13.5px; font-weight: 500; padding-right: 18px; }',
    '.tile.is-on .tn { color: var(--y-accent); }',
    '.tile .ts { display: block; font-size: 11.5px; color: var(--y-sub); margin-top: 2px; }',
    '.tile .ck { position: absolute; top: 9px; right: 9px; color: var(--y-accent); display: none; }',
    '.tile.is-on .ck { display: block; }',
    // Inputs (YueDialogs text input: pill field radius 14)
    '.field { display: flex; align-items: center; gap: 6px; background: var(--y-surface); border-radius: 14px; padding: 0 6px 0 12px; min-height: 42px; }',
    '.field-text { flex: 1; min-width: 0; color: var(--y-text); font-size: 13.5px; padding: 10px 0; }',
    '.field input, .field select { flex: 1; min-width: 0; border: none; outline: none; background: transparent; color: var(--y-text); font: inherit; font-size: 13.5px; padding: 10px 0; -webkit-appearance: none; appearance: none; }',
    '.field select { padding-right: 22px; background-image: linear-gradient(45deg, transparent 50%, var(--y-sub) 50%), linear-gradient(135deg, var(--y-sub) 50%, transparent 50%); background-position: calc(100% - 12px) 50%, calc(100% - 7px) 50%; background-size: 5px 5px, 5px 5px; background-repeat: no-repeat; }',
    '.field option { color: #1A1D21; background: #FFFFFF; }',
    '.field-label { font-size: 12px; color: var(--y-sub); margin: 2px 0 6px 2px; }',
    // Buttons
    '.btn { border: none; border-radius: 14px; padding: 10px 14px; font-size: 13px; font-weight: 500; cursor: pointer; background: var(--y-surface); color: var(--y-text); }',
    '.btn.primary { background: var(--y-accent); color: var(--y-on-accent); width: 100%; padding: 11px 14px; font-size: 13.5px; }',
    '.btn.link { background: transparent; color: var(--y-accent); padding: 6px 4px; }',
    '.btns { display: flex; gap: 8px; flex-wrap: wrap; }',
    '.btns .btn { flex: 1; }',
    '.steps { margin: 6px 0 2px; padding-left: 18px; font-size: 12.5px; line-height: 1.5; color: var(--y-text); }',
    '.steps li + li { margin-top: 4px; }',
    '.steps b { font-weight: 500; }',
    // Switch / SeekBar (YueTheme.tintSwitch / tintSeekBar)
    '.sw { -webkit-appearance: none; appearance: none; position: relative; width: 38px; height: 24px; margin: 0; flex-shrink: 0; cursor: pointer; background: none; border: none; outline: none; }',
    '.sw::before { content: ""; position: absolute; left: 2px; right: 2px; top: 5px; height: 14px; border-radius: 7px; background: var(--y-sw-track-off); transition: background 0.15s; }',
    '.sw::after { content: ""; position: absolute; left: 0; top: 2px; width: 20px; height: 20px; border-radius: 50%; background: var(--y-sw-thumb-off); box-shadow: 0 1px 3px rgba(0,0,0,0.32); transition: transform 0.15s, background 0.15s; }',
    '.sw:checked::before { background: var(--y-sw-track-on); }',
    '.sw:checked::after { background: var(--y-accent); transform: translateX(18px); }',
    '.sk { -webkit-appearance: none; appearance: none; width: 100%; height: 28px; margin: 0; background: transparent; cursor: pointer; --p: 50%; }',
    '.sk::-webkit-slider-runnable-track { height: 2px; border-radius: 1px; background: linear-gradient(to right, var(--y-accent) var(--p), var(--y-divider) var(--p)); }',
    '.sk::-webkit-slider-thumb { -webkit-appearance: none; width: 16px; height: 16px; margin-top: -7px; border-radius: 50%; background: var(--y-accent); border: none; }',
    '.sk:active::-webkit-slider-thumb { box-shadow: 0 0 0 9px var(--y-accent-soft); }',
    '.band { display: grid; grid-template-columns: 64px 1fr 48px; align-items: center; gap: 8px; font-size: 12px; color: var(--y-sub); font-variant-numeric: tabular-nums; }',
    '.band .bv { text-align: right; color: var(--y-text); }',
    // Toast
    '.toast { position: fixed; left: 50%; bottom: 150px; transform: translateX(-50%); z-index: 2147483647; max-width: 86vw; background: var(--y-text); color: var(--y-surface); border-radius: 14px; padding: 10px 14px; font-size: 13px; box-shadow: 0 6px 18px rgba(0,0,0,0.25); animation: y-fade 0.18s ease-out; }'
  ].join('\n');

  // YueIcons (Lucide 24×24, stroke 1.65)
  var ICON = {
    headphones: 'M4 13.5V12A8 8 0 0 1 20 12V13.5M4 13.5H6.8A1.2 1.2 0 0 1 8 14.7V18.3A1.2 1.2 0 0 1 6.8 19.5H5.5A1.5 1.5 0 0 1 4 18ZM17.2 13.5H20V18A1.5 1.5 0 0 1 18.5 19.5H17.2A1.2 1.2 0 0 1 16 18.3V14.7A1.2 1.2 0 0 1 17.2 13.5Z',
    play: 'M7 5.5L19 12L7 18.5Z',
    pause: 'M7 5H10V19H7ZM14 5H17V19H14Z',
    back: 'M15 18L9 12L15 6',
    forward: 'M9 18L15 12L9 6',
    settings: 'M12 8.5A3.5 3.5 0 1 0 12 15.5A3.5 3.5 0 1 0 12 8.5M12 2.5V4.8M12 19.2V21.5M5.3 5.3L6.9 6.9M17.1 17.1L18.7 18.7M2.5 12H4.8M19.2 12H21.5M5.3 18.7L6.9 17.1M17.1 6.9L18.7 5.3',
    close: 'M18 6L6 18M6 6L18 18',
    check: 'M5 12.5L9.5 17L19 7.5'
  };
  var SVG_NS = 'http://www.w3.org/2000/svg';

  function icon(name, size, filled) {
    var svg = document.createElementNS(SVG_NS, 'svg');
    svg.setAttribute('width', String(size));
    svg.setAttribute('height', String(size));
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', filled ? 'currentColor' : 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', filled ? '1.2' : '1.65');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    var path = document.createElementNS(SVG_NS, 'path');
    path.setAttribute('d', ICON[name]);
    svg.appendChild(path);
    return svg;
  }

  function el(tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text !== undefined) n.textContent = text;
    return n;
  }

  function iconBtn(cls, name, label, onClick, filled) {
    var b = el('button', 'ib ' + (cls || ''));
    b.type = 'button';
    b.setAttribute('aria-label', label);
    b.appendChild(icon(name, 20, filled));
    b.addEventListener('click', onClick);
    return b;
  }

  var ui = { host: null, root: null, fab: null, player: null, scrim: null, scroll: null, toastTimer: null };

  function ensureHost() {
    if (ui.host && ui.host.isConnected) return true;
    if (!document.body) return false;
    var host = document.createElement('yue-voice-ui');
    host.style.cssText = 'all: initial; position: static;';
    var shadow = host.attachShadow({ mode: 'closed' });
    var style = document.createElement('style');
    style.textContent = CSS;
    shadow.appendChild(style);
    var root = el('div', 'root');
    shadow.appendChild(root);
    document.body.appendChild(host);
    ui.host = host;
    ui.root = root;
    applyPalette();
    return true;
  }

  // Paragraph highlight lives in the page itself
  var highlightStyle = GM_addStyle('');
  function applyPalette() {
    var p = currentPalette();
    if (ui.root) ui.root.style.cssText = paletteVars(p);
    var css = '.yue-tts-active { background: ' + rgba(p.accent, p.isDark ? 56 : 34) + ' !important; border-radius: 8px; box-shadow: 0 0 0 4px ' + rgba(p.accent, p.isDark ? 56 : 34) + ' !important; transition: background 0.25s ease; }';
    if (highlightStyle && 'textContent' in highlightStyle) highlightStyle.textContent = css;
    else GM_addStyle(css);
  }

  if (darkMq && themeSrc.followSystem) {
    var onScheme = function () { applyPalette(); };
    if (darkMq.addEventListener) darkMq.addEventListener('change', onScheme);
    else if (darkMq.addListener) darkMq.addListener(onScheme);
  }

  function toast(text) {
    if (!ensureHost()) return;
    var t = el('div', 'toast', text);
    ui.root.appendChild(t);
    clearTimeout(ui.toastTimer);
    ui.toastTimer = setTimeout(function () { if (t.parentNode) t.parentNode.removeChild(t); }, 3200);
  }

  function makeSwitch(checked, label, onChange) {
    var cb = el('input', 'sw');
    cb.type = 'checkbox';
    cb.checked = checked;
    cb.setAttribute('aria-label', label);
    cb.addEventListener('change', function () { onChange(cb.checked); });
    return cb;
  }

  function switchRow(parent, label, checked, onChange) {
    var row = el('label', 'row');
    row.appendChild(el('span', 'row-label', label));
    row.appendChild(makeSwitch(checked, label, onChange));
    parent.appendChild(row);
  }

  function makeSeek(min, max, step, value, onInput, onCommit) {
    var inp = el('input', 'sk');
    inp.type = 'range';
    inp.min = String(min);
    inp.max = String(max);
    inp.step = String(step);
    inp.value = String(value);
    function paint() {
      inp.style.setProperty('--p', (((parseFloat(inp.value) - min) / (max - min)) * 100).toFixed(2) + '%');
    }
    paint();
    inp.addEventListener('input', function () { paint(); onInput(parseFloat(inp.value)); });
    if (onCommit) inp.addEventListener('change', function () { onCommit(parseFloat(inp.value)); });
    return inp;
  }

  function makeSelect(options, value, onChange) {
    var wrap = el('div', 'field');
    var sel = el('select');
    options.forEach(function (o) {
      var opt = el('option', '', o.label);
      opt.value = o.value;
      sel.appendChild(opt);
    });
    sel.value = value;
    sel.addEventListener('change', function () { onChange(sel.value); });
    wrap.appendChild(sel);
    return { wrap: wrap, select: sel };
  }

  function tile(name, sub, on, onClick) {
    var b = el('button', 'tile' + (on ? ' is-on' : ''));
    b.type = 'button';
    b.setAttribute('aria-pressed', on ? 'true' : 'false');
    b.appendChild(el('span', 'tn', name));
    b.appendChild(el('span', 'ts', sub));
    var ck = el('span', 'ck');
    ck.appendChild(icon('check', 16));
    b.appendChild(ck);
    b.addEventListener('click', onClick);
    return b;
  }

  function fmtRate(r) { return r.toFixed(2).replace(/0$/, '').replace(/\.$/, '.0') + 'x'; }

  function engineLabel() {
    if (azureActive()) return 'Microsoft · ' + getAzureVoice().name;
    if (getEngine() === 'azure' && state.azureBlocked) return 'Giọng của máy (Azure đang lỗi)';
    return 'Giọng của máy';
  }

  // ── Player bar ──────────────────────────────────────────────────────────

  function renderPlayer() {
    if (!state.playing) {
      if (ui.player && ui.player.parentNode) ui.player.parentNode.removeChild(ui.player);
      ui.player = null;
      updateFab();
      return;
    }
    if (!ensureHost()) return;
    var p = ui.player;
    if (!p) {
      p = el('div', 'player');
      p.setAttribute('role', 'region');
      p.setAttribute('aria-label', 'Yue Voice');
      ui.root.appendChild(p);
      ui.player = p;
    }
    while (p.firstChild) p.removeChild(p.firstChild);

    var top = el('div', 'p-top');
    var ic = el('div', 'p-ic');
    ic.appendChild(icon('headphones', 20));
    top.appendChild(ic);
    var tx = el('div', 'p-tx');
    tx.appendChild(el('div', 'p-title', (document.title || 'Yue Voice').trim()));
    tx.appendChild(el('div', 'p-sub', 'Đoạn ' + (state.index + 1) + ' / ' + state.chunks.length + ' · ' + engineLabel()));
    top.appendChild(tx);
    top.appendChild(iconBtn('ghost', 'close', 'Dừng đọc', stopReading));
    p.appendChild(top);

    if (state.notice) p.appendChild(el('div', 'p-notice', state.notice));

    var ctl = el('div', 'p-ctl');
    ctl.appendChild(iconBtn('', 'back', 'Đoạn trước', function () { if (state.index > 0) speakAt(state.index - 1); }));
    ctl.appendChild(iconBtn('main', state.paused ? 'play' : 'pause', state.paused ? 'Tiếp tục' : 'Tạm dừng', togglePause, true));
    ctl.appendChild(iconBtn('', 'forward', 'Đoạn sau', function () { if (state.index + 1 < state.chunks.length) speakAt(state.index + 1); }));
    var speed = el('button', 'ib speed', fmtRate(getRate()));
    speed.type = 'button';
    speed.setAttribute('aria-label', 'Đổi tốc độ đọc');
    speed.addEventListener('click', function () {
      var cur = getRate();
      var next = SPEEDS[0];
      for (var i = 0; i < SPEEDS.length; i++) {
        if (Math.abs(SPEEDS[i] - cur) < 0.05) { next = SPEEDS[(i + 1) % SPEEDS.length]; break; }
      }
      GM_setValue('tts_rate', String(next));
      renderPlayer();
      restartCurrent();
    });
    ctl.appendChild(speed);
    ctl.appendChild(iconBtn('', 'settings', 'Cài đặt Yue Voice', openSettings));
    p.appendChild(ctl);
    updateFab();
  }

  // ── Settings sheet ──────────────────────────────────────────────────────

  var sheetState = { showGuide: false, keyEditing: false, keyStatus: null, engineInfo: null, voices: null };

  function renderSettings() {
    if (!ui.scroll) return;
    var col = ui.scroll;
    var scrollTop = col.scrollTop;
    while (col.firstChild) col.removeChild(col.firstChild);

    var head = el('div', 'head');
    var hic = el('div', 'head-ic');
    hic.appendChild(icon('headphones', 20));
    head.appendChild(hic);
    var htx = el('div', 'head-tx');
    htx.appendChild(el('div', 'title', 'Yue Voice'));
    htx.appendChild(el('div', 'subtitle', 'Đọc truyện & báo · ' + engineLabel()));
    head.appendChild(htx);
    col.appendChild(head);

    // Engine choice
    col.appendChild(el('div', 'sec', 'Giọng đọc'));
    var grid = el('div', 'grid');
    grid.appendChild(tile('Giọng của máy', 'Miễn phí · không cần mạng', getEngine() === 'android', function () {
      GM_setValue('voice_engine', 'android');
      renderSettings();
      restartCurrent();
    }));
    grid.appendChild(tile('Microsoft', 'Hoài My, Nam Minh · cần key', getEngine() === 'azure', function () {
      GM_setValue('voice_engine', 'azure');
      state.azureBlocked = '';
      if (!getAzureKey()) sheetState.showGuide = true;
      renderSettings();
      restartCurrent();
    }));
    col.appendChild(grid);

    if (getEngine() === 'azure') renderAzureBox(col);
    else renderAndroidBox(col);

    var testBtn = el('button', 'btn primary', 'Nghe thử');
    testBtn.type = 'button';
    testBtn.addEventListener('click', function () { previewVoice(testBtn); });
    col.appendChild(testBtn);

    // Speed & pitch
    col.appendChild(el('div', 'sec', 'Tốc độ & cao độ'));
    var tune = el('div', 'box');
    var rateRow = el('div', 'band');
    rateRow.appendChild(el('span', '', 'Tốc độ'));
    var rateVal = el('span', 'bv', fmtRate(getRate()));
    rateRow.appendChild(makeSeek(0.6, 2.2, 0.05, getRate(), function (v) {
      GM_setValue('tts_rate', String(v));
      rateVal.textContent = fmtRate(v);
    }, function () { renderPlayer(); restartCurrent(); }));
    rateRow.appendChild(rateVal);
    tune.appendChild(rateRow);
    var pitchRow = el('div', 'band');
    pitchRow.appendChild(el('span', '', 'Cao độ'));
    var pitchVal = el('span', 'bv', getPitch().toFixed(2));
    pitchRow.appendChild(makeSeek(0.6, 1.6, 0.05, getPitch(), function (v) {
      GM_setValue('tts_pitch', String(v));
      pitchVal.textContent = v.toFixed(2);
    }, function () { restartCurrent(); }));
    pitchRow.appendChild(pitchVal);
    tune.appendChild(pitchRow);
    col.appendChild(tune);

    // Reading behaviour
    col.appendChild(el('div', 'sec', 'Khi đọc'));
    var opt = el('div', 'box');
    switchRow(opt, 'Tự chuyển chương tiếp theo', getAutoNext(), function (v) { GM_setValue('auto_next_chapter', v); });
    switchRow(opt, 'Tô sáng đoạn đang đọc', getHighlight(), function (v) {
      GM_setValue('highlight_paragraph', v);
      if (!v) clearHighlight();
    });
    switchRow(opt, 'Bỏ qua dòng quảng cáo, chú thích', getSkipJunk(), function (v) { GM_setValue('skip_junk_lines', v); });
    switchRow(opt, 'Hiện nút tai nghe nổi', getShowFab(), function (v) { GM_setValue('show_fab_button', v); updateFab(); });
    var sleepRow = el('div', 'row');
    sleepRow.appendChild(el('span', 'row-label', 'Hẹn giờ tắt'));
    var sleep = makeSelect([0, 15, 30, 45, 60, 90].map(function (m) {
      return { value: String(m), label: m === 0 ? 'Không' : (m + ' phút') };
    }), String(getSleepMinutes()), function (v) {
      GM_setValue('sleep_minutes', v);
      if (state.playing) armSleepTimer();
    });
    sleep.wrap.style.minWidth = '128px';
    sleepRow.appendChild(sleep.wrap);
    opt.appendChild(sleepRow);
    col.appendChild(opt);

    col.scrollTop = scrollTop;
  }

  function renderAndroidBox(col) {
    var box = el('div', 'box stack');

    var engRow = el('div', 'row');
    var engTx = el('div');
    engTx.appendChild(el('div', 'row-label', 'Bộ đọc của máy'));
    var info = sheetState.engineInfo;
    engTx.appendChild(el('div', 'note', info ? (info.activeLabel || info.activeEngine || 'Không rõ') : 'Đang kiểm tra...'));
    engRow.appendChild(engTx);
    var changeBtn = el('button', 'btn', 'Đổi bộ đọc');
    changeBtn.type = 'button';
    changeBtn.addEventListener('click', function () {
      if (typeof GM_tts.openEngineSettings === 'function') GM_tts.openEngineSettings();
      else GM_tts.openVoiceSettings();
      sheetState.engineInfo = null;
      sheetState.voices = null;
    });
    engRow.appendChild(changeBtn);
    box.appendChild(engRow);

    var voices = sheetState.voices;
    var viCount = 0;
    var opts = [{ value: '', label: 'Tự chọn theo ngôn ngữ trang' }];
    if (voices) {
      var vi = voices.filter(function (v) { return (v.lang || '').toLowerCase().indexOf('vi') === 0; });
      viCount = vi.length;
      vi.forEach(function (v, i) {
        opts.push({ value: v.name, label: 'Tiếng Việt ' + (i + 1) + (v.network ? ' · cần mạng' : ' · ngoại tuyến') });
      });
    }
    box.appendChild(el('div', 'field-label', 'Giọng tiếng Việt'));
    var sel = makeSelect(opts, getAndroidVoice(), function (v) {
      GM_setValue('android_voice', v);
      restartCurrent();
    });
    box.appendChild(sel.wrap);
    if (voices) {
      if (viCount) {
        box.appendChild(el('div', 'note', 'Có ' + viCount + ' giọng tiếng Việt trên máy.'));
      } else {
        box.appendChild(el('div', 'note err', 'Bộ đọc này chưa có giọng tiếng Việt. Hãy tải giọng, hoặc đổi sang bộ đọc khác.'));
        var dl = el('button', 'btn', 'Tải giọng tiếng Việt');
        dl.type = 'button';
        dl.addEventListener('click', function () { GM_tts.openVoiceSettings(); sheetState.voices = null; });
        box.appendChild(dl);
      }
    }
    col.appendChild(box);

    if (!info && typeof GM_tts.getEngineInfo === 'function') {
      GM_tts.getEngineInfo(function (i) { sheetState.engineInfo = i || {}; renderSettings(); });
    } else if (!info) {
      sheetState.engineInfo = { activeLabel: 'Mặc định của Android' };
    }
    if (!voices && typeof GM_tts.getVoices === 'function') {
      GM_tts.getVoices(function (list) { sheetState.voices = Array.isArray(list) ? list : []; renderSettings(); });
    }
  }

  function renderAzureBox(col) {
    var box = el('div', 'box stack');

    if (state.azureBlocked) box.appendChild(el('div', 'note err', state.azureBlocked + '. Yue đang đọc bằng giọng của máy.'));

    box.appendChild(el('div', 'field-label', 'Giọng Microsoft'));
    var vgrid = el('div', 'grid');
    vgrid.style.marginBottom = '0';
    AZURE_VOICES.forEach(function (v) {
      vgrid.appendChild(tile(v.name, v.sub, getAzureVoice().id === v.id, function () {
        GM_setValue('azure_voice', v.id);
        renderSettings();
        renderPlayer();
        restartCurrent();
      }));
    });
    box.appendChild(vgrid);

    box.appendChild(el('div', 'field-label', 'Key (KEY 1)'));
    // A saved key is never written back into the page DOM; it can only be replaced or removed.
    var hasKey = !!getAzureKey();
    var keyField = el('div', 'field');
    var keyInput = null;
    if (hasKey && !sheetState.keyEditing) {
      keyField.appendChild(el('span', 'field-text', 'Đã lưu key'));
      var replaceBtn = el('button', 'btn link', 'Thay key');
      replaceBtn.type = 'button';
      replaceBtn.addEventListener('click', function () {
        sheetState.keyEditing = true;
        renderSettings();
      });
      keyField.appendChild(replaceBtn);
      var removeBtn = el('button', 'btn link', 'Xóa key');
      removeBtn.type = 'button';
      removeBtn.addEventListener('click', function () {
        saveAzureKey('');
        renderSettings();
      });
      keyField.appendChild(removeBtn);
    } else {
      keyInput = el('input');
      keyInput.type = 'password';
      keyInput.autocomplete = 'off';
      keyInput.spellcheck = false;
      keyInput.placeholder = 'Dán key Azure Speech';
      keyInput.addEventListener('change', function () {
        if (!keyInput.value) return;
        saveAzureKey(keyInput.value);
        renderSettings();
      });
      keyField.appendChild(keyInput);
      if (hasKey) {
        var cancelBtn = el('button', 'btn link', 'Hủy');
        cancelBtn.type = 'button';
        cancelBtn.addEventListener('click', function () {
          sheetState.keyEditing = false;
          renderSettings();
        });
        keyField.appendChild(cancelBtn);
      }
    }
    box.appendChild(keyField);

    box.appendChild(el('div', 'field-label', 'Vùng (Location/Region)'));
    var region = makeSelect(AZURE_REGIONS.map(function (r) { return { value: r.id, label: r.name }; }), getAzureRegion(), function (v) {
      GM_setValue('azure_region', v);
      state.azureBlocked = '';
      sheetState.keyStatus = null;
      clearAzureCache();
      renderSettings();
    });
    box.appendChild(region.wrap);

    if (sheetState.keyStatus) box.appendChild(el('div', 'note ' + (sheetState.keyStatus.ok ? 'ok' : 'err'), sheetState.keyStatus.text));

    var btns = el('div', 'btns');
    var check = el('button', 'btn', 'Kiểm tra key');
    check.type = 'button';
    check.addEventListener('click', function () {
      if (keyInput && keyInput.value) saveAzureKey(keyInput.value);
      checkAzureKey(check);
    });
    btns.appendChild(check);
    var guideBtn = el('button', 'btn', sheetState.showGuide ? 'Ẩn hướng dẫn' : 'Cách lấy key');
    guideBtn.type = 'button';
    guideBtn.addEventListener('click', function () {
      sheetState.showGuide = !sheetState.showGuide;
      renderSettings();
    });
    btns.appendChild(guideBtn);
    box.appendChild(btns);

    if (sheetState.showGuide) {
      var steps = el('ol', 'steps');
      [
        ['Mở ', 'Azure Portal', ' và đăng nhập bằng tài khoản Microsoft (Outlook, Hotmail…). Lần đầu Azure có thể hỏi thẻ để xác minh, gói miễn phí không trừ tiền.'],
        ['Tạo tài nguyên ', 'Speech', ' (Dịch vụ giọng nói). Ở mục Pricing tier chọn ', 'Free F0', ', vùng chọn ', 'Southeast Asia', '.'],
        ['Tạo xong, mở ', 'Keys and Endpoint', ', sao chép ', 'KEY 1', ' và xem ', 'Location/Region', '.'],
        ['Dán key vào ô trên, chọn đúng vùng rồi bấm ', 'Kiểm tra key', '.']
      ].forEach(function (parts) {
        var li = el('li');
        parts.forEach(function (t, i) { li.appendChild(i % 2 ? el('b', '', t) : document.createTextNode(t)); });
        steps.appendChild(li);
      });
      box.appendChild(steps);
      var portal = el('button', 'btn', 'Mở Azure Portal');
      portal.type = 'button';
      portal.addEventListener('click', function () {
        if (typeof GM_openInTab === 'function') GM_openInTab(AZURE_PORTAL_URL, { active: true });
        else window.open(AZURE_PORTAL_URL, '_blank');
      });
      box.appendChild(portal);
    }

    box.appendChild(el('div', 'note', 'Gói Free F0 miễn phí khoảng 0,5 triệu ký tự mỗi tháng. Key chỉ lưu trên máy này và chỉ gửi tới Microsoft. Khi Azure lỗi hoặc hết hạn mức, Yue tự đọc tiếp bằng giọng của máy.'));
    col.appendChild(box);
  }

  function checkAzureKey(btn) {
    var key = getAzureKey();
    if (!key) {
      sheetState.keyStatus = { ok: false, text: 'Hãy dán key trước.' };
      renderSettings();
      return;
    }
    btn.textContent = 'Đang kiểm tra...';
    btn.disabled = true;
    GM_xmlhttpRequest({
      method: 'GET',
      url: 'https://' + getAzureRegion() + '.tts.speech.microsoft.com/cognitiveservices/voices/list',
      headers: { 'Ocp-Apim-Subscription-Key': key },
      timeout: 15000,
      onload: function (res) {
        if (res.status >= 200 && res.status < 300) {
          var vi = 0;
          try {
            var list = JSON.parse(res.responseText);
            for (var i = 0; i < list.length; i++) if (String(list[i].Locale || '').indexOf('vi-') === 0) vi++;
          } catch (_) {}
          state.azureBlocked = '';
          sheetState.keyStatus = { ok: true, text: 'Key hợp lệ' + (vi ? ', có ' + vi + ' giọng tiếng Việt.' : '.') };
        } else {
          sheetState.keyStatus = { ok: false, text: azureErrorText(res.status) + '.' };
        }
        renderSettings();
      },
      onerror: function () { sheetState.keyStatus = { ok: false, text: azureErrorText(0) + '.' }; renderSettings(); },
      ontimeout: function () { sheetState.keyStatus = { ok: false, text: 'Azure phản hồi quá lâu.' }; renderSettings(); }
    });
  }

  var PREVIEW_TEXT = 'Xin chào, đây là giọng đọc của trình duyệt Yue. Chúc bạn nghe truyện vui vẻ.';

  function previewVoice(btn) {
    var label = 'Nghe thử';
    btn.textContent = 'Đang phát...';
    function done() { btn.textContent = label; }
    if (state.playing && !state.paused) togglePause();
    GM_tts.stop();
    stopAudio();
    if (getEngine() === 'azure' && getAzureKey()) {
      azureSynthesize(PREVIEW_TEXT, function (url) {
        if (!state.audio) state.audio = new Audio();
        var a = state.audio;
        a.onended = function () { done(); try { URL.revokeObjectURL(url); } catch (_) {} };
        a.onerror = done;
        a.src = url;
        state.audioIdx = -2;
        var p = a.play();
        if (p && p.catch) p.catch(done);
      }, function (err) {
        sheetState.keyStatus = { ok: false, text: err.text + '.' };
        renderSettings();
      });
      return;
    }
    if (getEngine() === 'azure') {
      sheetState.keyStatus = { ok: false, text: 'Hãy dán key Azure trước khi nghe thử.' };
      renderSettings();
      return;
    }
    speakAndroid(PREVIEW_TEXT, {
      onDone: done,
      onError: function () { btn.textContent = 'Không đọc được, hãy kiểm tra bộ đọc'; },
      onMissingVoice: function () { btn.textContent = 'Máy chưa có giọng tiếng Việt'; }
    });
  }

  function openSettings() {
    if (ui.scrim || !ensureHost()) return;
    sheetState.engineInfo = null;
    sheetState.voices = null;
    sheetState.keyStatus = null;
    var scrim = el('div', 'scrim');
    var sheet = el('div', 'sheet');
    sheet.setAttribute('role', 'dialog');
    sheet.setAttribute('aria-label', 'Cài đặt Yue Voice');
    sheet.appendChild(el('div', 'handle'));
    var scroll = el('div', 'scroll');
    sheet.appendChild(scroll);
    scrim.appendChild(sheet);
    scrim.addEventListener('click', function (e) { if (e.target === scrim) closeSettings(); });
    ui.root.appendChild(scrim);
    ui.scrim = scrim;
    ui.scroll = scroll;
    renderSettings();
  }

  function closeSettings() {
    if (ui.scrim && ui.scrim.parentNode) ui.scrim.parentNode.removeChild(ui.scrim);
    ui.scrim = null;
    ui.scroll = null;
    renderPlayer();
  }

  document.addEventListener('keydown', function (e) {
    if (e.key === 'Escape' && ui.scrim) closeSettings();
  }, true);

  // When the user comes back from Android's TTS settings, refresh engine/voice info.
  document.addEventListener('visibilitychange', function () {
    if (document.visibilityState === 'visible' && ui.scrim && getEngine() === 'android') {
      sheetState.engineInfo = null;
      sheetState.voices = null;
      renderSettings();
    }
  });

  // ── Floating button ─────────────────────────────────────────────────────

  var readable = null;

  function updateFab() {
    var want = getShowFab() && !!readable && !state.playing;
    if (want && !ui.fab && ensureHost()) {
      var fab = el('button', 'fab');
      fab.type = 'button';
      fab.setAttribute('aria-label', 'Đọc trang này');
      fab.appendChild(icon('headphones', 22));
      fab.addEventListener('click', startReading);
      ui.root.appendChild(fab);
      ui.fab = fab;
    }
    if (ui.fab) ui.fab.style.display = want ? 'flex' : 'none';
  }

  // ─────────────────────────────────────────────────────────────────────────
  // Boot
  // ─────────────────────────────────────────────────────────────────────────

  GM_registerMenuCommand('Đọc trang này ngay', startReading);
  GM_registerMenuCommand('Cài đặt giọng & Tùy chỉnh', openSettings);
  GM_registerMenuCommand('Dừng đọc', stopReading);

  // Retired Gemini engine: wipe its stored key and options.
  ['tts_engine', 'gemini_api_key', 'gemini_model', 'gemini_voice'].forEach(function (k) {
    if (GM_getValue(k, undefined) !== undefined) GM_deleteValue(k);
  });

  // Seed defaults so Yue's toolbar custom-settings sheet lists them
  getEngine();
  getRate();
  getPitch();
  getAzureRegion();
  getAzureVoice();
  getAutoNext();
  getHighlight();
  getShowFab();
  getSkipJunk();
  getSleepMinutes();

  applyPalette();
  readable = findContentRoot();
  updateFab();

  window.addEventListener('pagehide', function () {
    GM_tts.stop();
    stopAudio();
    clearAzureCache();
  });

  try {
    var ts = Number(sessionStorage.getItem('yue_voice_autonext') || 0);
    if (ts && (Date.now() - ts) < 20000) {
      sessionStorage.removeItem('yue_voice_autonext');
      setTimeout(startReading, 600);
    }
  } catch (_) {}
})();
