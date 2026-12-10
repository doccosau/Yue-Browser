(function () {
  'use strict';
  var state = window.__yueTranslateState || (window.__yueTranslateState = {
    nodes: [],
    originals: [],
    active: false,
    targetLang: '',
    reqSeq: 0,
    inflight: {}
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
    var added = [];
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
      added.push({ i: idx, t: raw });
    }
    return added;
  }

  function sendPendingChunks(items, seq) {
    if (!items.length) {
      postMsg({ type: 'TRANSLATE_DONE', seq: seq, count: 0 });
      return;
    }
    var idx = 0;
    function nextBatch() {
      if (!state.active || state.reqSeq !== seq || idx >= items.length) {
        if (state.reqSeq === seq) postMsg({ type: 'TRANSLATE_DONE', seq: seq, count: items.length });
        return;
      }
      var batch = [];
      var charBudget = 0;
      while (idx < items.length && batch.length < 28 && charBudget < 2600) {
        var it = items[idx++];
        batch.push(it);
        charBudget += it.t.length;
      }
      var batchId = 'b_' + seq + '_' + idx;
      state.inflight[batchId] = function () {
        setTimeout(nextBatch, 20);
      };
      postMsg({
        type: 'TRANSLATE_BATCH',
        seq: seq,
        batchId: batchId,
        tl: state.targetLang,
        items: batch
      });
    }
    nextBatch();
  }

  window.__yueTranslateApi = {
    start: function (targetLang) {
      if (!targetLang) return;
      state.reqSeq += 1;
      var seq = state.reqSeq;
      state.targetLang = targetLang;
      state.active = true;
      // If previously translated to another language, restore originals first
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
      state.reqSeq += 1;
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
