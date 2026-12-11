(function () {
  'use strict';
  var state = window.__yueTranslateState || (window.__yueTranslateState = {
    nodes: [],
    originals: [],
    active: false,
    targetLang: '',
    sourceLang: 'auto',
    showOriginal: false,
    reqSeq: 0,
    inflight: {},
    observer: null,
    dynTimer: 0
  });

  function postMsg(obj) {
    try {
      if (window.__yueChannel && window.__yueChannel.postMessage) {
        window.__yueChannel.postMessage(JSON.stringify(obj));
      }
    } catch (_) {}
  }

  function collectNewNodes() {
    if (!document.body) return [];
    var skipTags = { SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, TEXTAREA: 1, CODE: 1, PRE: 1, SVG: 1 };
    var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
    var vh = window.innerHeight || 800;
    var visible = [];
    var rest = [];
    var n;
    while ((n = walker.nextNode())) {
      if (n.__yueTrSeen) continue;
      var p = n.parentElement;
      if (!p || skipTags[p.tagName]) continue;
      if (p.closest && p.closest('[translate="no"], .notranslate, code, pre, script, style')) continue;
      var raw = n.nodeValue;
      if (!raw) continue;
      var trimmed = raw.trim();
      if (trimmed.length < 2 || /^[\d\s.,:%+\-*/=()\[\]{}|<>]+$/.test(trimmed)) continue;
      n.__yueTrSeen = true;
      var idx = state.nodes.length;
      state.nodes.push(n);
      state.originals.push(raw);
      var item = { i: idx, t: raw };
      try {
        var r = p.getBoundingClientRect();
        if (r.width > 0 && r.height > 0 && r.bottom >= -150 && r.top <= vh + 500) {
          visible.push(item);
          continue;
        }
      } catch (_) {}
      rest.push(item);
    }
    return visible.concat(rest);
  }

  function sendPendingChunks(items, seq) {
    if (!items.length) {
      postMsg({ type: 'TRANSLATE_DONE', seq: seq, count: 0 });
      return;
    }
    var batches = [];
    var idx = 0;
    while (idx < items.length) {
      var batch = [];
      var charBudget = 0;
      while (idx < items.length && batch.length < 40 && charBudget < 3800) {
        var it = items[idx++];
        batch.push(it);
        charBudget += it.t.length;
      }
      batches.push(batch);
    }

    var cursor = 0;
    var activeCount = 0;
    var maxConcurrent = 4;

    function pump() {
      if (!state.active || state.reqSeq !== seq) return;
      while (activeCount < maxConcurrent && cursor < batches.length) {
        var bIdx = cursor++;
        var batch = batches[bIdx];
        var batchId = 'b_' + seq + '_' + bIdx;
        activeCount++;
        state.inflight[batchId] = function () {
          activeCount--;
          if (state.reqSeq !== seq) return;
          if (cursor >= batches.length && activeCount === 0) {
            postMsg({ type: 'TRANSLATE_DONE', seq: seq, count: items.length });
          } else {
            pump();
          }
        };
        postMsg({
          type: 'TRANSLATE_BATCH',
          seq: seq,
          batchId: batchId,
          sl: state.sourceLang || 'auto',
          tl: state.targetLang,
          items: batch
        });
      }
    }
    pump();
  }

  function stopObserver() {
    if (state.dynTimer) {
      clearTimeout(state.dynTimer);
      state.dynTimer = 0;
    }
    if (state.observer) {
      try { state.observer.disconnect(); } catch (_) {}
      state.observer = null;
    }
  }

  function startObserver() {
    stopObserver();
    if (!window.MutationObserver || !document.body) return;
    state.observer = new MutationObserver(function () {
      if (!state.active || state.showOriginal || state.dynTimer) return;
      state.dynTimer = setTimeout(function () {
        state.dynTimer = 0;
        if (state.active && !state.showOriginal && window.__yueTranslateApi) {
          window.__yueTranslateApi.translateMoreDynamic();
        }
      }, 550);
    });
    try {
      state.observer.observe(document.body, { childList: true, subtree: true });
    } catch (_) {}
  }

  window.__yueTranslateApi = {
    start: function (targetLang, sourceLang) {
      if (!targetLang) return;
      state.reqSeq += 1;
      var seq = state.reqSeq;
      state.targetLang = targetLang;
      state.sourceLang = sourceLang || 'auto';
      state.showOriginal = false;
      state.active = true;
      for (var k = 0; k < state.nodes.length; k++) {
        try {
          state.nodes[k].nodeValue = state.originals[k];
          state.nodes[k].__yueTrSeen = false;
        } catch (_) {}
      }
      state.nodes = [];
      state.originals = [];
      state.inflight = {};
      var items = collectNewNodes();
      postMsg({ type: 'TRANSLATE_PROGRESS', seq: seq, total: items.length, done: 0 });
      sendPendingChunks(items, seq);
      startObserver();
    },
    applyBatch: function (seq, batchId, results) {
      if (!state.active || state.reqSeq !== seq) return;
      if (results && results.length) {
        for (var i = 0; i < results.length; i++) {
          var r = results[i];
          var node = state.nodes[r.i];
          if (node && r.t) {
            try { node.nodeValue = r.t; } catch (_) {}
          }
        }
      }
      var cb = state.inflight[batchId];
      if (cb) {
        delete state.inflight[batchId];
        cb();
      }
    },
    restoreOriginal: function () {
      state.active = false;
      state.showOriginal = true;
      state.reqSeq += 1;
      stopObserver();
      for (var i = 0; i < state.nodes.length; i++) {
        try {
          state.nodes[i].nodeValue = state.originals[i];
        } catch (_) {}
      }
    },
    translateMoreDynamic: function () {
      if (!state.active) return;
      var more = collectNewNodes();
      if (more.length) sendPendingChunks(more, state.reqSeq);
    }
  };
})();
