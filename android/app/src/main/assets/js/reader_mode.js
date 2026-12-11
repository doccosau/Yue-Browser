(function(){
  try {
    var badRe = /(?:^|[^a-z0-9])(nav|footer|header|aside|sidebar|comment|comments|menu|promo|ad|ads|advert|social|share|related|recommend|cookie|popup|modal)(?:[^a-z0-9]|$)/i;
    function isHidden(el) {
      if (!el || el.nodeType !== 1) return false;
      if (el.getAttribute('aria-hidden') === 'true' || el.hidden) return true;
      var s = window.getComputedStyle(el);
      return s && (s.display === 'none' || s.visibility === 'hidden');
    }
    function textLen(el) {
      return (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().length;
    }
    function linkLen(el) {
      var links = el.querySelectorAll('a');
      var n = 0;
      for (var i = 0; i < links.length; i++) n += textLen(links[i]);
      return n;
    }
    var candidates = document.querySelectorAll('article, main, [role="main"], .post-content, .article-content, .entry-content, .content, #content, div, section');
    var best = null;
    var bestScore = 0;
    for (var i = 0; i < candidates.length; i++) {
      var el = candidates[i];
      if (isHidden(el)) continue;
      var cls = (el.className || '') + ' ' + (el.id || '');
      var tag = el.tagName ? el.tagName.toLowerCase() : '';
      var ps = el.querySelectorAll('p');
      var pText = 0;
      for (var j = 0; j < ps.length; j++) {
        var t = textLen(ps[j]);
        if (t >= 35) pText += t;
      }
      if (pText < 120 && tag !== 'article') continue;
      var total = Math.max(1, textLen(el));
      var ld = linkLen(el) / total;
      if (ld > 0.48) continue;
      var score = pText * (1 - ld);
      if (tag === 'article' || tag === 'main') score *= 1.45;
      if (badRe.test(cls)) score *= 0.35;
      if (score > bestScore) {
        bestScore = score;
        best = el;
      }
    }
    if (!best) best = document.body;

    var blocks = [];
    var seen = Object.create(null);
    function pushBlock(t, c, alt) {
      var v = (c || '').replace(/\s+/g, ' ').trim();
      if (!v) return;
      if (t !== 'img' && v.length < 18 && t === 'p') return;
      var key = t + ':' + v.slice(0, 80);
      if (seen[key]) return;
      seen[key] = 1;
      blocks.push({ t: t, c: v, a: alt || '' });
    }
    var nodes = best.querySelectorAll('h1,h2,h3,h4,h5,h6,p,blockquote,li,pre,figcaption,table,img');
    for (var k = 0; k < nodes.length && blocks.length < 480; k++) {
      var nd = nodes[k];
      if (isHidden(nd)) continue;
      var cur = nd.parentElement;
      var skip = false;
      while (cur && cur !== best) {
        var cid = (cur.className || '') + ' ' + (cur.id || '');
        var ct = cur.tagName ? cur.tagName.toLowerCase() : '';
        if (ct === 'nav' || ct === 'aside' || ct === 'footer' || badRe.test(cid)) {
          skip = true;
          break;
        }
        cur = cur.parentElement;
      }
      if (skip) continue;
      var nt = nd.tagName.toLowerCase();
      if (nt === 'img') {
        var lazySrc = nd.getAttribute('data-src') || nd.getAttribute('data-original') || nd.getAttribute('data-lazy-src') || '';
        var liveSrc = nd.currentSrc || nd.getAttribute('src') || '';
        var src = (lazySrc && (!liveSrc || liveSrc.indexOf('data:image/') === 0)) ? lazySrc : (liveSrc || lazySrc);
        if (!src || src.indexOf('data:image/svg') === 0) continue;
        var rect = nd.getBoundingClientRect();
        if (rect.width > 0 && rect.width < 90 && rect.height < 90) continue;
        try { src = new URL(src, location.href).href; } catch (e) {}
        pushBlock('img', src, nd.getAttribute('alt') || '');
      } else if (nt === 'h1' || nt === 'h2' || nt === 'h3' || nt === 'h4' || nt === 'h5' || nt === 'h6') {
        pushBlock('h', nd.innerText || nd.textContent || '');
      } else if (nt === 'blockquote' || nt === 'pre' || nt === 'figcaption') {
        pushBlock('q', nd.innerText || nd.textContent || '');
      } else if (nt === 'table') {
        var rows = nd.querySelectorAll('tr');
        for (var ri = 0; ri < rows.length && ri < 24; ri++) {
          var cells = rows[ri].querySelectorAll('th,td');
          var rowVals = [];
          for (var ci = 0; ci < cells.length; ci++) {
            var cv = (cells[ci].innerText || cells[ci].textContent || '').replace(/\s+/g, ' ').trim();
            if (cv) rowVals.push(cv);
          }
          if (rowVals.length) pushBlock('p', rowVals.join('  |  '));
        }
      } else if (nt === 'li') {
        pushBlock('li', nd.innerText || nd.textContent || '');
      } else {
        pushBlock('p', nd.innerText || nd.textContent || '');
      }
    }

    var h1 = document.querySelector('h1');
    var ogTitle = document.querySelector('meta[property="og:title"]');
    var title = (h1 && textLen(h1) > 4 ? (h1.innerText || h1.textContent) : (ogTitle ? ogTitle.getAttribute('content') : document.title)) || document.title || '';
    var metaAuthor = document.querySelector('meta[name="author"], [rel="author"], .author, .byline');
    var byline = metaAuthor ? (metaAuthor.getAttribute('content') || metaAuthor.innerText || '') : '';
    var ogSite = document.querySelector('meta[property="og:site_name"]');
    var site = (ogSite && ogSite.getAttribute('content')) || location.hostname || '';
    return JSON.stringify({
      title: title.replace(/\s+/g, ' ').trim(),
      byline: byline.replace(/\s+/g, ' ').trim(),
      siteName: site,
      blocks: blocks
    });
  } catch (err) {
    return JSON.stringify({ title: document.title || '', byline: '', siteName: location.hostname || '', blocks: [] });
  }
})();
