(function () {
  'use strict';
  var P = JSON.parse(Folio.params());
  var F = window.F = { page: 0, pages: 1, paged: !!P.paged, ready: false };
  var root = document.documentElement;
  root.classList.add('folio-wait');
  var style = document.createElement('style');
  style.id = 'folio-style';
  style.textContent = P.css;
  (document.head || root).appendChild(style);
  P.tap = P.tap | 0; P.turn = P.turn | 0;

  // The exact width of a page. window.innerWidth is a whole number, but a screen of 1080 pixels at 2.625 is 411.43 wide:
  // counting pages with 411 moved the text half a pixel further on every page, off the edge in a long chapter.
  var PW = 0;
  function W() { return PW || window.innerWidth || 1; }
  /** Text from a link, or as it is when its % codes are broken (that would stop the whole tap). */
  function dec(s) { try { return decodeURIComponent(s); } catch (x) { return s; } }
  function body() { return document.body; }
  function modeClass() {
    root.classList.toggle('folio-paged', F.paged);
    root.classList.toggle('folio-scroll', !F.paged);
  }
  modeClass();

  /** Word tables keep their words whole; one that is still wider than the page then breaks them instead of running off it. */
  function fitTables() {
    if (!body().classList.contains('folio-office')) return;
    var ts = document.querySelectorAll('.tbl > table'), wide = [], i;
    for (i = 0; i < ts.length; i++) ts[i].classList.remove('tight');
    for (i = 0; i < ts.length; i++) if (ts[i].offsetWidth > ts[i].parentNode.clientWidth + 1) wide.push(ts[i]);
    for (i = 0; i < wide.length; i++) wide[i].classList.add('tight');
  }
  /**
   * A book's table that is wider than the page would run over the next page (or off the screen when scrolling): its
   * letters get smaller first, and if that isn't enough its long words break.
   */
  function fitBookTables() {
    var c = body().classList;
    if (c.contains('folio-office') || SHEET || DECK || (c.contains('folio-doc') && !F.paged)) return;     // a note's table scrolls sideways there
    var ts = document.querySelectorAll('table'), wide = [], i, k;
    if (!ts.length) return;
    for (i = 0; i < ts.length; i++) ts[i].classList.remove('folio-small', 'folio-smaller', 'folio-tight');
    function over(t) { return !t.parentNode.closest('table') && t.offsetWidth > room(t) + 1; }
    for (i = 0; i < ts.length; i++) if (over(ts[i])) wide.push(ts[i]);
    var steps = ['folio-small', 'folio-smaller', 'folio-tight'];
    for (k = 0; k < 3 && wide.length; k++) {
      for (i = 0; i < wide.length; i++) wide[i].classList.add(steps[k]);
      wide = wide.filter(over);
    }
  }
  /** How wide the inside of the block around t is. */
  function room(t) {
    var p = t.parentNode, s = getComputedStyle(p), w = p === body() ? W() : p.clientWidth;
    if (!w) return Infinity;                // an inline parent has no width of its own
    return Math.min(w, W()) - (parseFloat(s.paddingLeft) || 0) - (parseFloat(s.paddingRight) || 0);
  }
  function measure() {
    var b = body();
    if (!b) return;
    HP = null;
    if (F.paged) PW = b.getBoundingClientRect().width || 0; else PW = 0;
    fitTables();
    fitBookTables();
    if (!F.paged) return;
    F.pages = Math.max(1, Math.round(body().scrollWidth / W()));
  }
  // spreadsheets scroll inside their own box; everything else scrolls the page
  var SHEET = false, DECK = false, SB = null;
  function initKind() {
    var b = body();
    if (!b) return;
    SHEET = b.classList.contains('folio-sheet');
    DECK = b.classList.contains('folio-deck');
    SB = SHEET ? document.querySelector('.sheetbox') : null;
  }
  function scTop() { return SB ? SB.scrollTop : window.scrollY; }
  function viewH() { return SB ? SB.clientHeight : window.innerHeight; }
  function fullH() { return SB ? SB.scrollHeight : root.scrollHeight; }
  function maxScroll() { return Math.max(0, fullH() - viewH()); }
  function scTo(y) { if (SB) SB.scrollTop = y; else window.scrollTo(window.scrollX, y); }
  function scBy(dy) { (SB || window).scrollBy({ top: dy, behavior: P.turn === 2 ? 'auto' : 'smooth' }); }

  // ---- which entry of the contents the page belongs to: one file often holds several chapters ----
  // P.heads has the anchor of each entry that points into this file, in the order of the contents ('' for its start).
  var HEADS = null, HP = null;        // HP: where each of them is when paged, as [page, starts at its top]
  function initHeads() {
    var list = P.heads || [], i;
    HEADS = [];
    for (i = 0; i < list.length; i++) HEADS.push(list[i] ? findAnchor(list[i]) : body());
    // pages before the first entry still belong to the chapter before, unless they only hold a picture or an ornament
    var r = document.createRange(), first = null;
    for (i = 0; i < HEADS.length; i++) {
      if (HEADS[i] === body()) return;
      if (HEADS[i] && (!first || HEADS[i].compareDocumentPosition(first) & 4)) first = HEADS[i];
    }
    if (!first) { HEADS = null; return; }
    r.setStart(body(), 0); r.setEndBefore(first);
    if (r.toString().replace(/\s+/g, '').length < 200) HEADS[HEADS.indexOf(first)] = body();
  }
  function headPages() {
    if (HP) return HP;
    var left = body().getBoundingClientRect().left;      // moves with the pages, also while they slide
    return HP = HEADS.map(function (el) {
      if (el === body()) return [0, true];
      if (!el || !el.getClientRects().length) return null;
      var r = el.getBoundingClientRect();
      return [Math.floor((r.left - left + 2) / W()), r.top < P.top + 40];
    });
  }
  /** The entry the reader is in (-1: before the first), and the last page of it (-1 when scrolling). */
  function reportHead() {
    if (!HEADS || !HEADS.length || SB || DECK || !Folio.onHead) return;
    var i, at = -1, best = -Infinity, end = -1;
    if (F.paged) {
      var hp = headPages();
      for (i = 0; i < hp.length; i++) if (hp[i] && hp[i][0] <= F.page && hp[i][0] >= best) { best = hp[i][0]; at = i; }
      end = F.pages - 1;
      for (i = 0; i < hp.length; i++) if (hp[i] && hp[i][0] > F.page) end = Math.min(end, hp[i][1] ? hp[i][0] - 1 : hp[i][0]);
    } else {
      var line = scTop() >= maxScroll() - 2 ? window.innerHeight : Math.max(P.top + 8, window.innerHeight * 0.2);
      for (i = 0; i < HEADS.length; i++) {
        var el = HEADS[i];
        if (!el || (el !== body() && !el.getClientRects().length)) continue;
        var y = el === body() ? -1e9 : el.getBoundingClientRect().top;
        if (y <= line && y >= best) { best = y; at = i; }
      }
    }
    Folio.onHead(at, end);
  }

  function report() {
    reportHead();
    var f = frac(), end;
    if (F.paged) end = F.pages <= 1 ? 1 : (F.page + 1) / F.pages;
    else { var m = maxScroll(); end = m <= 0 ? 1 : Math.min(1, (scTop() + viewH()) / fullH()); if (scTop() >= m - 2) end = 1; }
    if (DECK && !F.paged) { var sl = currentSlide(); Folio.onPos(f, end, sl[0], sl[1]); return; }
    Folio.onPos(f, end, F.paged ? F.page : 0, F.paged ? F.pages : 0);
  }

  // ---- keeping the place when the page is laid out again (text size, margins, theme, a turned phone, late pictures) ----
  // The first text on the page is remembered until the reader moves, and the new layout opens on the page that holds it.
  // Keeping only the fraction read slipped back by up to a page at every change.
  var KEEP = null, keepTimer = 0, heldTop = -1;
  /** The reader moved: the place to keep is worked out afresh once they rest. */
  function moved() {
    KEEP = null;
    clearTimeout(keepTimer);
    keepTimer = setTimeout(remember, 300);
  }
  function charRect(n, o) {
    var r = document.createRange();
    r.setStart(n, o); r.setEnd(n, o + 1);
    var l = r.getClientRects();
    return l.length ? l[0] : null;
  }
  /** Is this rectangle on the page now shown, or after it? */
  function reached(rect) { return F.paged ? rect.left > -1 : rect.top >= Math.min(P.top, 8); }
  function middle() { return F.paged ? (F.page + 0.5) / F.pages : frac(); }
  function remember() {
    clearTimeout(keepTimer);
    if (!F.ready || SB || DECK || dragging || !body()) return;
    KEEP = { f: middle() };
    if (F.paged) hold();
    var w = document.createTreeWalker(body(), NodeFilter.SHOW_TEXT, null), n, nodes = [], r = document.createRange();
    while ((n = w.nextNode())) if (/\S/.test(n.data) && !skipNode(n)) nodes.push(n);
    /** The last box of a run of text; null when it isn't laid out (a folded section). */
    function box(k) { r.selectNodeContents(nodes[k]); var l = r.getClientRects(); return l.length ? l[l.length - 1] : null; }
    var lo = 0, hi = nodes.length;
    while (lo < hi) {
      var mid = (lo + hi) >> 1, k = mid, b = null;
      while (k < hi && !(b = box(k))) k++;
      if (!b || reached(b)) hi = mid; else lo = k + 1;
    }
    while (lo < nodes.length && !box(lo)) lo++;
    if (lo >= nodes.length) return;
    n = nodes[lo];
    var a = 0, z = n.data.length - 1;
    while (a < z) {
      var m = (a + z) >> 1, q = m, c = null;
      while (q < z && !(c = charRect(n, q))) q++;
      if (!c || reached(c)) z = m; else a = q + 1;
    }
    while (a < n.data.length - 1 && !charRect(n, a)) a++;
    var at = charRect(n, a);
    // a page that holds only a picture has no text of its own: its fraction will do
    if (!at || (F.paged ? at.left >= W() : at.top >= window.innerHeight)) return;
    r = document.createRange();
    r.setStart(n, a); r.collapse(true);     // stays right when highlights split the text around it
    KEEP.r = r; KEEP.y = at.top;
  }
  /** Keeps exactly this place (an element, or a character of a text) rather than the first text on its page. */
  function keepAt(n, o) {
    if (!n || SB || DECK) return;
    clearTimeout(keepTimer);
    var r = document.createRange(), b = o === undefined ? n.getBoundingClientRect() : charRect(n, o);
    if (o === undefined) r.setStartBefore(n); else r.setStart(n, o);
    r.collapse(true);
    KEEP = { f: middle(), r: r, y: b ? b.top : undefined };
    heldTop = scTop();
  }
  /** The page exactly in place, with no slide under way, so that boxes can be measured. */
  function hold() {
    var b = body();
    b.style.transition = 'none'; b.style.transform = 'translate3d(' + (-F.page * W()) + 'px,0,0)';
  }
  function putBack(k) {
    var c = k.r && k.r.startContainer, rect = null;
    if (F.paged && body()) hold();
    if (c && c.isConnected) {
      if (c.nodeType === 3) { for (var o = Math.min(k.r.startOffset, c.data.length - 1); o >= 0 && o < c.data.length && !rect; o++) rect = charRect(c, o); }
      else rect = (c.childNodes[k.r.startOffset] && c.childNodes[k.r.startOffset].getBoundingClientRect ? c.childNodes[k.r.startOffset] : c).getBoundingClientRect();
      if (rect && !rect.width && !rect.height) rect = null;
    }
    if (!rect) { if (F.paged) setPage(Math.floor(k.f * F.pages + 1e-4), false); else { scTo(Math.round(k.f * maxScroll())); report(); } }
    else if (F.paged) setPage(Math.floor((rect.left + F.page * W() + 2) / W()), false);
    else { scTo(scTop() + rect.top - (k.y === undefined ? P.top : k.y)); report(); }
    clearTimeout(keepTimer);
    KEEP = k;                               // still the same place, however many changes follow
    heldTop = scTop();
  }
  /** [index of the slide in view (0-based, whole deck), slide count]. */
  function currentSlide() {
    var deck = document.querySelector('.deck'), list = document.querySelectorAll('.sw');
    var total = deck ? +deck.getAttribute('data-total') || list.length : list.length;
    var line = Math.max(P.top, window.innerHeight * 0.35), cur = list.length ? list[0] : null;
    for (var i = 0; i < list.length; i++) { if (list[i].getBoundingClientRect().top <= line) cur = list[i]; else break; }
    var n = cur ? parseInt((cur.id || 's1').substring(1), 10) || 1 : 1;
    return [n - 1, total];
  }
  var fadeTimer = 0;
  function setPage(p, anim) {
    p = Math.max(0, Math.min(F.pages - 1, p | 0));
    var prev = F.page;
    F.page = p;
    var b = body(); if (!b) return;
    var tf = 'translate3d(' + (-p * W()) + 'px,0,0)';
    clearTimeout(fadeTimer);
    if (anim && P.turn === 1 && prev !== p) {
      b.style.transition = 'opacity 110ms ease-in';
      b.style.opacity = '0';
      fadeTimer = setTimeout(function () {
        b.style.transition = 'none';
        b.style.transform = tf;
        void b.offsetWidth;
        b.style.transition = 'opacity 170ms ease-out';
        b.style.opacity = '1';
      }, 110);
    } else {
      b.style.transition = anim && P.turn === 0 ? 'transform 270ms cubic-bezier(.22,.8,.24,1)' : 'none';
      b.style.transform = tf;
      b.style.opacity = '';
    }
    moved();
    report();
  }
  function frac() {
    if (F.paged) return F.pages <= 1 ? 0 : F.page / F.pages;
    var m = maxScroll();
    return m <= 0 ? 0 : scTop() / m;
  }
  function goFrac(f) {
    if (F.paged) setPage(Math.floor(f * F.pages + 1e-4), false);
    else { scTo(Math.round(f * maxScroll())); report(); }
  }
  function findAnchor(id) {
    if (!id) return null;
    var d = dec(id);                        // a contents list may write it with % codes
    return document.getElementById(id) || document.getElementsByName(id)[0] || document.getElementById(d) || document.getElementsByName(d)[0] || null;
  }
  /** Bring a rectangle (viewport coords) into view: its page, or ~30% down the screen when scrolling. */
  function showRect(rect) {
    if (F.paged) setPage(Math.floor((rect.left + F.page * W() + 2) / W()), false);
    else { window.scrollTo(window.scrollX, Math.max(0, rect.top + window.scrollY - window.innerHeight * 0.3)); report(); }
  }
  function showEl(el) {
    if (SB) { el.scrollIntoView({ block: 'center', inline: 'center' }); report(); }
    else showRect(el.getBoundingClientRect());
  }

  // ---- Obsidian-style folding (Markdown) ----
  function sectionOf(h) { var s = h && h.parentNode; return s && s.classList && s.classList.contains('fold') ? s : null; }
  function reveal(el) {
    for (var n = el; n && n !== document.body; n = n.parentNode) {
      if (n.classList && n.classList.contains('fold') && n.classList.contains('collapsed') && !(sectionOf(el) === n && el.classList && el.classList.contains('fh'))) n.classList.remove('collapsed');
    }
  }
  function afterFold(keepEl) {
    if (F.paged) {
      measure();
      if (keepEl) { var r = keepEl.getBoundingClientRect(); setPage(Math.floor((r.left + F.page * W() + 2) / W()), false); }
      else setPage(Math.min(F.page, F.pages - 1), false);
    } else report();
  }
  function toggleFold(h) {
    var s = sectionOf(h);
    if (!s) return;
    var collapsed = s.classList.toggle('collapsed');
    if (!collapsed) {
      var b = s.querySelector(':scope > .fold-body');
      if (b) { b.classList.remove('fold-in'); void b.offsetWidth; b.classList.add('fold-in'); }
    }
    Folio.onFold(h.id, collapsed);
    afterFold(h);
  }
  F.foldAll = function (collapse) {
    var list = document.querySelectorAll('section.fold');
    var ids = [];
    for (var i = 0; i < list.length; i++) {
      list[i].classList.toggle('collapsed', collapse);
      var h = list[i].querySelector(':scope > .fh');
      if (collapse && h) ids.push(h.id);
    }
    Folio.setFolds(JSON.stringify(ids));
    if (F.paged) { measure(); setPage(0, false); } else { window.scrollTo(0, 0); report(); }
  };
  function applyFolds(ids) {
    if (!ids || !ids.length) return;
    for (var i = 0; i < ids.length; i++) {
      var s = sectionOf(document.getElementById(ids[i]));
      if (s) s.classList.add('collapsed');
    }
  }

  function goAnchor(id) {
    var el = findAnchor(id);
    if (!el) return false;
    reveal(el);
    if (F.paged) measure();
    if (F.paged) {
      var r = el.getBoundingClientRect();
      setPage(Math.floor((r.left + F.page * W() + 2) / W()), false);
    } else if (SB) {
      el.scrollIntoView({ block: 'start' });
      report();
    } else {
      window.scrollTo(window.scrollX, Math.max(0, el.getBoundingClientRect().top + window.scrollY - P.top));
      report();
    }
    return true;
  }
  F.goAnchor = goAnchor;
  F.goFrac = goFrac;

  // ---- text index: the chapter's visible text with whitespace collapsed (must match the app's search) ----
  var IDX = null;
  var WS = /[\s\u00a0\ufeff]/;
  function skipNode(n) {
    for (var p = n.parentNode; p && p !== document.body; p = p.parentNode) {
      var t = p.nodeName;
      if (t === 'SCRIPT' || t === 'STYLE' || t === 'NOSCRIPT' || t === 'TITLE') return true;
      if (t === 'svg' && p.getAttribute('class') === 'noidx') return true;
    }
    return false;
  }
  /** One character in small letters, always one character, as in the app's own index. */
  function lowerOf(ch) { var l = ch.toLowerCase(); return l.length === 1 ? l : ch; }
  function index() {
    if (IDX) return IDX;
    var chars = [], nodes = [], offs = [];
    var lastSpace = true;
    var w = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
    var n;
    while ((n = w.nextNode())) {
      if (skipNode(n)) continue;
      var d = n.data;
      for (var i = 0; i < d.length; i++) {
        var ch = d.charAt(i);
        if (ch === '\u00ad') continue;
        if (WS.test(ch)) { if (lastSpace) continue; ch = ' '; lastSpace = true; } else lastSpace = false;
        chars.push(ch); nodes.push(n); offs.push(i);
      }
    }
    var lower = new Array(chars.length);
    for (var k = 0; k < chars.length; k++) lower[k] = lowerOf(chars[k]);
    IDX = { text: chars.join(''), lower: lower.join(''), nodes: nodes, offs: offs };
    return IDX;
  }
  /** Normalized index of the first character at or after a DOM point. */
  function pointIndex(container, offset) {
    var I = index();
    var r = document.createRange();
    try { r.setStart(container, offset); } catch (x) { return 0; }
    var lo = 0, hi = I.nodes.length;
    while (lo < hi) {
      var mid = (lo + hi) >> 1, c;
      try { c = r.comparePoint(I.nodes[mid], I.offs[mid]); } catch (x) { c = 1; }
      if (c < 0) lo = mid + 1; else hi = mid;
    }
    return lo;
  }
  /** Wraps [start,end) of the index in elements made by make(); returns them in document order. */
  function wrapRange(start, end, make, at) {
    var I = at || index();
    end = Math.min(end, I.text.length);
    if (start >= end) return [];
    var segs = [], i = start;
    while (i < end) {
      var node = I.nodes[i], j = i;
      while (j + 1 < end && I.nodes[j + 1] === node) j++;
      segs.push([node, I.offs[i], I.offs[j] + 1]);
      i = j + 1;
    }
    var out = [];
    for (var k = segs.length - 1; k >= 0; k--) {
      var s = segs[k];
      if (!s[0].parentNode) continue;
      var r = document.createRange();
      r.setStart(s[0], s[1]); r.setEnd(s[0], s[2]);
      var m = make();
      try { r.surroundContents(m); out.unshift(m); } catch (x) {}
    }
    IDX = null;
    return out;
  }
  function unwrap(selector) {
    var list = document.querySelectorAll(selector);
    var parents = [];
    for (var i = 0; i < list.length; i++) {
      var m = list[i], p = m.parentNode;
      if (!p) continue;
      while (m.firstChild) p.insertBefore(m.firstChild, m);
      p.removeChild(m);
      parents.push(p);
    }
    for (var k = 0; k < parents.length; k++) parents[k].normalize();
    if (list.length) IDX = null;
  }
  function rectOfIndex(i) {
    var I = index();
    if (!I.nodes.length) return null;
    i = Math.max(0, Math.min(I.nodes.length - 1, i));
    var r = document.createRange();
    r.setStart(I.nodes[i], I.offs[i]); r.setEnd(I.nodes[i], I.offs[i] + 1);
    var rects = r.getClientRects();
    return rects.length ? rects[0] : r.getBoundingClientRect();
  }
  F._text = function () { return index().text; };
  F.goOffset = function (i) {
    var I = index();
    if (!I.nodes.length) return;
    var n = I.nodes[Math.max(0, Math.min(I.nodes.length - 1, i))];
    reveal(n.parentNode);
    if (F.paged) measure();
    if (SB) { showEl(n.parentNode); return; }
    var rect = rectOfIndex(i);
    if (rect) showRect(rect);
  };

  // ---- selection \u2192 highlights ----
  F.selInfo = function () {
    var s = window.getSelection();
    if (!s || s.isCollapsed || !s.rangeCount) return null;
    var r = s.getRangeAt(0);
    var I = index();
    var a = pointIndex(r.startContainer, r.startOffset), b = pointIndex(r.endContainer, r.endOffset);
    while (a < b && I.text.charAt(a) === ' ') a++;
    while (b > a && I.text.charAt(b - 1) === ' ') b--;
    if (b <= a) return null;
    return JSON.stringify({ start: a, end: b, text: spaced(I, a, b) });
  };
  /** The nearest ancestor that starts a line of its own. */
  function blockOf(n) {
    for (var p = n.parentNode; p && p !== document.body; p = p.parentNode) if (!/^(inline|contents|ruby)/.test(getComputedStyle(p).display)) return p;
    return document.body;
  }
  function breakBetween(a, b) {
    if (blockOf(a) !== blockOf(b)) return true;
    var w = document.createTreeWalker(document.body, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, null), n;
    w.currentNode = a;
    while ((n = w.nextNode()) && n !== b) if (n.nodeName.toLowerCase() === 'br') return true;
    return false;
  }
  /** The text for people: two paragraphs whose file has nothing between them get a space ("end. Start", not "end.Start"). */
  function spaced(I, a, b) {
    var out = '', from = a;
    for (var i = a + 1; i < b; i++) {
      if (I.nodes[i] === I.nodes[i - 1] || I.text.charAt(i) === ' ' || I.text.charAt(i - 1) === ' ') continue;
      if (breakBetween(I.nodes[i - 1], I.nodes[i])) { out += I.text.substring(from, i) + ' '; from = i; }
    }
    return out + I.text.substring(from, b);
  }
  F.clearSel = function () { var s = window.getSelection(); if (s) s.removeAllRanges(); };
  function hlClass(h) { return 'folio-hl c-' + (h.c || 'y') + (h.note ? ' has-note' : ''); }
  function tight(s) { return s.replace(/[\s\u00a0\ufeff\u00ad]+/g, ''); }
  /**
   * Where a highlight is now: its place, or, when a note or book was changed outside Folio and other words stand there,
   * the nearest place with its words. Spaces don't count (the saved text has some the page lacks).
   */
  function whereHl(h) {
    var I = index(), t = h.t || '', at = [h.start, h.end];
    var cut = t.length > 1200 && t.charAt(t.length - 1) === '\u2026';       // only the start of a long one is saved
    var want = tight(cut ? t.slice(0, -1) : t);
    if (!want) return at;
    var now = tight(I.text.substring(h.start, h.end));
    if (cut ? now.substring(0, want.length) === want : now === want) return at;
    var map = [], all = '', i;
    for (i = 0; i < I.text.length; i++) if (I.text.charAt(i) !== ' ') map.push(i);
    all = tight(I.text);
    if (all.length !== map.length) return at;
    var best = -1;
    for (var p = all.indexOf(want); p >= 0; p = all.indexOf(want, p + 1)) if (best < 0 || Math.abs(map[p] - h.start) < Math.abs(map[best] - h.start)) best = p;
    if (best < 0) return at;
    return [map[best], cut ? map[best] + h.end - h.start : map[best + want.length - 1] + 1];
  }
  function markOf(id) { return document.querySelector('mark[data-hl="' + id + '"]'); }
  F.goHl = function (id, offset) { var m = markOf(id); F.goOffset(m ? pointIndex(m, 0) : offset); };
  function markHl(h, at, I) {
    wrapRange(at[0], at[1], function () {
      var m = document.createElement('mark');
      m.className = hlClass(h);
      m.setAttribute('data-hl', h.id);
      return m;
    }, I);
  }
  /**
   * All the highlights of a chapter as it opens. Finding a place takes reading the whole chapter, so it is read once and
   * they are marked from the last to the first: marking one moves nothing before it. Where two overlap, one at a time.
   */
  function addHls(list) {
    var I = index(), at = [], i;
    for (i = 0; i < list.length; i++) at.push({ h: list[i], r: whereHl(list[i]) });
    at.sort(function (a, b) { return a.r[0] - b.r[0]; });
    for (i = 1; i < at.length; i++) if (at[i].r[0] < at[i - 1].r[1]) { list.forEach(F.addHl); return; }
    for (i = at.length - 1; i >= 0; i--) markHl(at[i].h, at[i].r, I);
  }
  F.addHl = function (h) {
    markHl(h, whereHl(h));
    if (F.paged && F.ready) { var p = F.page; measure(); if (F.page >= F.pages) setPage(F.pages - 1, false); else F.page = p; }
  };
  F.updateHl = function (h) {
    var list = document.querySelectorAll('mark[data-hl="' + h.id + '"]');
    for (var i = 0; i < list.length; i++) list[i].className = hlClass(h);
  };
  F.removeHl = function (id) { unwrap('mark[data-hl="' + id + '"]'); };

  // ---- search hit ----
  F.find = function (start, len, q) {
    unwrap('mark.folio-hit');
    var I = index();
    q = (q || '').split('').map(lowerOf).join('');
    if (I.lower.substr(start, len) !== q) {
      // fall back to the occurrence nearest the expected spot
      var best = -1, pos = I.lower.indexOf(q);
      while (pos >= 0) { if (best < 0 || Math.abs(pos - start) < Math.abs(best - start)) best = pos; pos = I.lower.indexOf(q, pos + 1); }
      if (best < 0) return false;
      start = best;
    }
    var marks = wrapRange(start, start + len, function () { var m = document.createElement('mark'); m.className = 'folio-hit'; return m; });
    if (!marks.length) return false;
    reveal(marks[0]);
    if (F.paged) measure();
    showEl(marks[0]);
    var last = marks[marks.length - 1].getBoundingClientRect(), first = marks[0].getBoundingClientRect();
    if (Folio.hitAt) Folio.hitAt(F.paged && last.left >= W() ? first.bottom : last.bottom);
    return true;
  };
  F.clearFind = function () { unwrap('mark.folio-hit'); };

  F.next = function () {
    if (!F.ready) return;
    closePop();
    if (F.paged) {
      if (F.page < F.pages - 1) setPage(F.page + 1, true); else Folio.next();
    } else {
      if (scTop() >= maxScroll() - 2) Folio.next();
      else scBy(SB ? viewH() - 40 : window.innerHeight - P.top - P.bottom - 24);
    }
  };
  F.prev = function () {
    if (!F.ready) return;
    closePop();
    if (F.paged) {
      if (F.page > 0) setPage(F.page - 1, true); else Folio.prev();
    } else {
      if (scTop() <= 2) Folio.prev();
      else scBy(-(SB ? viewH() - 40 : window.innerHeight - P.top - P.bottom - 24));
    }
  };
  F.setCss = function (css, paged, top, bottom) {
    if (!F.ready) {         // still loading: start() lays the page out and goes to the place, nothing is to be kept yet
      P.top = top; P.bottom = bottom;
      style.textContent = css;
      F.paged = !!paged;
      modeClass();
      return;
    }
    if (!KEEP) remember();
    var keep = KEEP || { f: frac() };
    P.top = top; P.bottom = bottom;
    style.textContent = css;
    F.paged = !!paged;
    modeClass();
    var b = body();
    if (b && !F.paged) { b.style.transform = 'none'; b.style.transition = 'none'; b.style.opacity = ''; }
    requestAnimationFrame(function () { measure(); freeze(); putBack(keep); });
  };
  F.setOpts = function (tap, turn) { P.tap = tap | 0; P.turn = turn | 0; };
  F.frac = frac;

  function relayout(k) {
    if (!F.ready) return;
    var keep = k || KEEP || { f: middle() };     // too late to look at the page: it has already been laid out again
    measure();
    freeze();
    putBack(keep);
  }

  /** Black drawings with nothing behind them can't be seen on a dark page: they are marked, and dark themes turn them light. */
  function markInk() {
    if (SHEET || DECK || body().classList.contains('folio-doc')) return;       // Folio draws those itself
    var list = document.querySelectorAll('svg'), left = 4000;
    for (var i = 0; i < list.length; i++) {
      var g = list[i];
      if (g.parentNode.closest && g.parentNode.closest('svg')) continue;
      if (g.querySelector('image, foreignObject, linearGradient, radialGradient, pattern, style, a')) continue;
      var parts = g.querySelectorAll('path, line, polyline, polygon, rect, circle, ellipse, text, tspan, use'), dark = 0, k;
      if ((left -= parts.length) < 0) return;
      g.classList.add('folio-ink');         // the page's own light text colour must not count as the drawing's
      for (k = 0; k < parts.length; k++) {
        var s = getComputedStyle(parts[k]), f = inkOf(s.fill, s.fillOpacity), t = inkOf(s.stroke, s.strokeOpacity);
        if (f > 0 || t > 0) break;
        if (f < 0 || t < 0) dark++;
      }
      if (k < parts.length || !dark) g.classList.remove('folio-ink');
    }
  }
  /** -1 for dark ink, 0 for no paint, 1 for a light or a real colour. */
  function inkOf(c, opacity) {
    if (!c || c === 'none' || +opacity === 0) return 0;
    var m = /^rgba?\((\d+), (\d+), (\d+)(?:, ([\d.]+))?\)$/.exec(c);
    if (!m) return 1;
    if (m[4] !== undefined && +m[4] === 0) return 0;
    var r = +m[1], g = +m[2], b = +m[3];
    if (Math.max(r, g, b) - Math.min(r, g, b) > 60) return 1;
    return (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255 > 0.35 ? 1 : -1;
  }

  // ---- spreadsheet frozen panes: sticky offsets for the frozen rows / columns ----
  function freeze() {
    if (!SB) return;
    var t = SB.querySelector('table.xl');
    if (!t) return;
    var sl = SB.scrollLeft, stp = SB.scrollTop, i, k;
    var stuck = t.querySelectorAll('[data-fc], tr.fz > *');
    for (i = 0; i < stuck.length; i++) { stuck[i].style.left = ''; stuck[i].style.top = ''; }
    SB.scrollLeft = 0; SB.scrollTop = 0;
    var rows = t.querySelectorAll('tr.fz'), tops = [];
    for (i = 0; i < rows.length; i++) tops.push(rows[i].offsetTop);
    var heads = t.querySelectorAll('thead th[data-fc]'), lefts = [];
    for (i = 0; i < heads.length; i++) lefts.push([heads[i].getAttribute('data-fc'), heads[i].offsetLeft]);
    for (i = 0; i < rows.length; i++) { var cs = rows[i].children; for (k = 0; k < cs.length; k++) cs[k].style.top = tops[i] + 'px'; }
    for (i = 0; i < lefts.length; i++) {
      var cells = t.querySelectorAll('[data-fc="' + lefts[i][0] + '"]');
      for (k = 0; k < cells.length; k++) cells[k].style.left = lefts[i][1] + 'px';
    }
    SB.scrollLeft = sl; SB.scrollTop = stp;
  }

  // ---- pinch to zoom (spreadsheets and slides) ----
  var Z = +P.zoom > 0 ? +P.zoom : 1, pinch = null;
  function zoomable() { return SHEET || DECK; }
  function zMin() { return SHEET ? 0.4 : 1; }
  function zMax() { return SHEET ? 3 : 4; }
  function zTarget() { return SB ? SB.querySelector('.xlwrap') : document.querySelector('.deck'); }
  function applyZoom() { Z = Math.max(zMin(), Math.min(zMax(), Z)); root.style.setProperty('--z', String(Z)); }
  function tdist(t) { var dx = t[0].clientX - t[1].clientX, dy = t[0].clientY - t[1].clientY; return Math.sqrt(dx * dx + dy * dy) || 1; }

  function start() {
    if (F.ready) return;
    F.ready = true;
    initKind();
    if (getComputedStyle(body()).direction === 'rtl') root.classList.add('folio-rtl');
    root.classList.add('folio-ltr');        // from here on pages run left to right, whichever way the words do
    markInk();
    if (zoomable()) applyZoom();
    freeze();
    applyFolds(P.folds);
    if (P.hls && P.hls.length) addHls(P.hls);
    initHeads();
    measure();
    // pictures still loading will change the layout: until the reader moves, the page belongs at the place asked for
    var early = document.readyState !== 'complete', placed = false;
    if (P.find) { placed = F.find(P.find.start, P.find.len, P.find.q); if (placed && early) keepAt(document.querySelector('mark.folio-hit')); }
    if (P.goHl && markOf(P.goHl)) P.offset = pointIndex(markOf(P.goHl), 0);
    if (!placed && P.offset >= 0 && P.offset !== undefined && P.offset !== null) {
      F.goOffset(P.offset);
      placed = true;
      var I = index(), at = Math.max(0, Math.min(I.nodes.length - 1, P.offset));
      if (early && I.nodes.length) keepAt(I.nodes[at], I.offs[at]);
    }
    if (!placed && P.anchor && goAnchor(P.anchor)) { placed = true; if (early) keepAt(findAnchor(P.anchor)); }
    if (!placed) {
      goFrac(P.frac || 0);
      if (early) { clearTimeout(keepTimer); KEEP = { f: P.frac || 0 }; heldTop = scTop(); }
    }
    root.classList.remove('folio-wait');
    Folio.ready();
    report();       // the app listens to this page only from here on
  }

  document.addEventListener('DOMContentLoaded', function () {
    setTimeout(start, 1200);
    var imgs = document.images, pending = 0;
    for (var i = 0; i < imgs.length; i++) if (!imgs[i].complete) pending++;
    if (pending === 0) {
      if (document.fonts && document.fonts.ready) document.fonts.ready.then(function () { requestAnimationFrame(start); });
      else start();
    }
  });
  window.addEventListener('load', function () { if (F.ready) { relayout(); if (KEEP && !KEEP.r) remember(); } else start(); });
  window.addEventListener('resize', function () { var k = KEEP; setTimeout(function () { relayout(k); }, 60); });

  var scrollTimer = 0;
  document.addEventListener('scroll', function () {
    // pages are turned by moving the body; dragging a selection to the edge can scroll the window as well, which would leave every page askew
    if (F.paged && (window.scrollX || window.scrollY)) window.scrollTo(0, 0);
    if (F.paged || !F.ready) return;
    if (Math.abs(scTop() - heldTop) > 2) { heldTop = -1; moved(); }
    clearTimeout(scrollTimer);
    scrollTimer = setTimeout(report, 120);
  }, { passive: true, capture: true });

  // ---- footnote popups ----
  var pop = null;
  function closePop() {
    if (!pop) return;
    var p = pop; pop = null;
    p.classList.remove('open');
    setTimeout(function () { if (p.parentNode) p.parentNode.removeChild(p); }, 220);
  }
  F.closePop = function () { var had = !!pop; closePop(); return had; };
  function isNoteref(a) {
    var t = (a.getAttribute('epub:type') || '') + ' ' + (a.getAttribute('role') || '') + ' ' + (a.getAttribute('type') || '');
    if (/noteref/i.test(t)) return true;
    var txt = (a.textContent || '').trim();
    if (txt.length > 0 && txt.length <= 5 && /^[\[(]?([0-9]{1,3}|[a-z]|[ivx]{1,4}|[*\u2020\u2021\u00a7\u00b6]{1,3})[\])]?$/i.test(txt)) {
      if (a.closest('sup') || a.querySelector('sup')) return true;
      if (/(note|fn|footnote|endnote)/i.test((a.className || '') + ' ' + (a.id || '') + ' ' + (a.getAttribute('href') || ''))) return true;
    }
    return false;
  }
  function noteBlock(doc, id) {
    var el = doc.getElementById(id) || doc.getElementsByName(id)[0];
    if (!el) return null;
    var block = /^(ASIDE|LI|DD|P|DIV|SECTION|TD|BLOCKQUOTE)$/.test(el.nodeName) ? el : el.closest('aside, li, dd, p, div, section, td, blockquote');
    return block || el;
  }
  function popup(block, go, ref) {
    closePop();
    var wrap = document.createElement('div');
    wrap.className = 'folio-pop';
    var card = document.createElement('div');
    card.className = 'folio-pop-card';
    var b = document.createElement('div');
    b.className = 'folio-pop-body';
    b.innerHTML = block.innerHTML;
    var ids = b.querySelectorAll('[id]');
    for (var i = 0; i < ids.length; i++) ids[i].removeAttribute('id');
    var links = b.querySelectorAll('a');
    var refId = ref && ref.id ? ref.id : (ref && ref.parentNode && ref.parentNode.id ? ref.parentNode.id : '');
    var refText = ref ? (ref.textContent || '').trim() : '';
    for (var k = 0; k < links.length; k++) {
      var L = links[k], txt = (L.textContent || '').trim(), h = L.getAttribute('href') || '';
      var back = /^(\u21a9|\u2191|back|return|\^)/i.test(txt) || /backlink|noteref/i.test((L.getAttribute('epub:type') || '') + ' ' + (L.getAttribute('role') || ''))
        || (refId && h.slice(-(refId.length + 1)) === '#' + refId) || (k === 0 && refText && txt === refText);
      if (back) L.parentNode.removeChild(L);
      else L.removeAttribute('href');
    }
    var first = b.firstElementChild || b;
    if (first.firstChild && first.firstChild.nodeType === 3) first.firstChild.data = first.firstChild.data.replace(/^[\s.)\]]+/, '');
    card.appendChild(b);
    var g = document.createElement('div');
    g.className = 'folio-pop-go';
    g.textContent = 'Go to note \u203a';
    g.addEventListener('click', function (e) { e.stopPropagation(); closePop(); go(); });
    card.appendChild(g);
    wrap.appendChild(card);
    wrap.addEventListener('click', function (e) { if (e.target === wrap) closePop(); });
    root.appendChild(wrap);
    pop = wrap;
    requestAnimationFrame(function () { requestAnimationFrame(function () { wrap.classList.add('open'); }); });
  }
  /** Tells the app a link is followed, so that Back can return here. */
  function leaving() { try { Folio.leaving(); } catch (x) {} }
  function tryFootnote(a) {
    if (!isNoteref(a)) return false;
    var href = a.getAttribute('href') || '';
    var u;
    try { u = new URL(href, location.href); } catch (x) { return false; }
    if (!u.hash) return false;
    var id = dec(u.hash.substring(1));
    var block = null, go;
    if (u.pathname === location.pathname) {
      block = noteBlock(document, id);
      go = function () { leaving(); goAnchor(id); };
    } else {
      var html = Folio.footnote(dec(u.pathname.substring(1)));
      if (html) {
        var doc = new DOMParser().parseFromString(html, 'text/html');
        block = noteBlock(doc, id);
      }
      go = function () { location.href = u.href; };
    }
    if (!block || !(block.textContent || '').trim()) return false;
    popup(block, go, a);
    return true;
  }

  // ---- touch: swipe / tap zones ----
  var sx = 0, sy = 0, st = 0, dragging = false, multi = false, inPop = false, imgTap = null;
  var swipeBlocked = false;
  function hScrollable(el) {
    for (var n = el; n && n !== document.body && n !== document; n = n.parentNode) {
      if (n.nodeType === 1 && n.scrollWidth > n.clientWidth + 2) {
        var o = getComputedStyle(n).overflowX;
        if (o === 'auto' || o === 'scroll') return true;
      }
    }
    return false;
  }
  function insidePop(el) { for (var n = el; n; n = n.parentNode) if (n.classList && n.classList.contains('folio-pop')) return true; return false; }
  /** A swipe that won't be finished: a second finger came down, or the system took the touch over. The page goes back. */
  function dropSwipe() {
    if (dragging && F.paged) setPage(F.page, true);
    dragging = false;
  }
  document.addEventListener('touchcancel', function (e) {
    dropSwipe();
    if (pinch) { pinch.tg.style.transform = ''; pinch.tg.style.willChange = ''; pinch = null; }
    multi = e.touches.length > 0;
  }, { passive: true });
  document.addEventListener('touchstart', function (e) {
    multi = e.touches.length > 1;
    if (multi) dropSwipe();
    if (e.touches.length === 2 && zoomable() && F.ready) {
      var tg = zTarget();
      if (tg) {
        var r = tg.getBoundingClientRect();
        var mx = (e.touches[0].clientX + e.touches[1].clientX) / 2, my = (e.touches[0].clientY + e.touches[1].clientY) / 2;
        pinch = { d: tdist(e.touches), s: 1, tg: tg, mx: mx, my: my, ox: mx - r.left, oy: my - r.top };
        tg.style.transformOrigin = pinch.ox + 'px ' + pinch.oy + 'px';
        tg.style.willChange = 'transform';
      }
    }
    var t = e.touches[0];
    sx = t.clientX; sy = t.clientY; st = Date.now(); dragging = false; swipeBlocked = false;
    inPop = insidePop(e.target);
  }, { passive: true });
  document.addEventListener('touchmove', function (e) {
    if (pinch && e.touches.length === 2) {
      var nz = Math.max(zMin(), Math.min(zMax(), Z * tdist(e.touches) / pinch.d));
      pinch.s = nz / Z;
      pinch.tg.style.transform = 'scale(' + pinch.s + ')';
      return;
    }
    if (multi || !F.ready || inPop) return;
    if (!F.paged) {
      // scroll layout: a horizontal swipe turns a screenful, like a page
      if (SHEET || DECK || swipeBlocked) return;
      var u = e.touches[0], ux = u.clientX - sx, uy = u.clientY - sy;
      if (!dragging && Math.abs(ux) > 12 && Math.abs(ux) > Math.abs(uy) * 1.3 && !hasSelection()) {
        if (hScrollable(e.target)) swipeBlocked = true; else dragging = true;
      }
      return;
    }
    var t = e.touches[0], dx = t.clientX - sx, dy = t.clientY - sy;
    if (!dragging && Math.abs(dx) > 12 && Math.abs(dx) > Math.abs(dy) * 1.3 && !hasSelection()) { dragging = true; closePop(); }
    if (dragging && P.turn === 0) {
      var edge = (dx > 0 && F.page === 0) || (dx < 0 && F.page === F.pages - 1);
      var b = body();
      b.style.transition = 'none';
      b.style.transform = 'translate3d(' + (-F.page * W() + (edge ? dx * 0.25 : dx)) + 'px,0,0)';
    }
  }, { passive: true });
  document.addEventListener('touchend', function (e) {
    if (pinch && e.touches.length < 2) {
      var p = pinch;
      pinch = null;
      p.tg.style.transform = '';
      p.tg.style.willChange = '';
      var nz = Math.max(zMin(), Math.min(zMax(), Z * p.s));
      if (Math.abs(nz - Z) > 0.005) {
        var k = nz / Z;
        Z = nz;
        applyZoom();
        freeze();
        var r2 = p.tg.getBoundingClientRect();
        var dx = r2.left + p.ox * k - p.mx, dy = r2.top + p.oy * k - p.my;
        if (SB) { SB.scrollLeft += dx; SB.scrollTop += dy; } else window.scrollBy(dx, dy);
        if (Folio.zoom) Folio.zoom(Z);
        report();
      }
    }
    if (multi) { if (e.touches.length === 0) multi = false; return; }
    if (inPop) return;
    var t = e.changedTouches[0], dx = t.clientX - sx, dy = t.clientY - sy, dt = Date.now() - st;
    if (dragging) {
      dragging = false;
      var v = Math.abs(dx) / Math.max(1, dt);
      if (!F.paged) { if (Math.abs(dx) > W() * 0.18 || v > 0.35) { if (dx < 0) F.next(); else F.prev(); } return; }
      if (Math.abs(dx) > W() * 0.18 || v > 0.35) { if (dx < 0) F.next(); else F.prev(); }
      else setPage(F.page, true);
      return;
    }
    if (hasSelection()) return;
    if (Math.abs(dx) < 12 && Math.abs(dy) < 12 && dt < 380) {
      if (pop) { closePop(); return; }
      var x = t.clientX / W();
      var center = x >= 0.27 && x <= 0.73;
      var el = e.target;
      while (el && el !== document) {
        if (el.tagName) {
          var tag = el.tagName.toLowerCase();
          if (tag === 'a' && el.getAttribute('href')) return;
          if (el.classList && el.classList.contains('fh')) { toggleFold(el); return; }
          if (tag === 'mark' && el.classList.contains('folio-hl')) {
            if (el.closest('a[href]')) return;      // a link inside a highlight: the tap follows it
            Folio.hlTap(el.getAttribute('data-hl'));
            return;
          }
          if (center && (tag === 'img' || tag === 'image')) {
            // double-tap a picture to open it; a single tap still shows the menu
            var src = tag === 'img' ? (el.currentSrc || el.src) : (el.getAttribute('href') || el.getAttribute('xlink:href'));
            if (src) {
              try { src = new URL(src, location.href).href; } catch (x) {}
              if (imgTap && imgTap.src === src && Date.now() - imgTap.t < 320) { clearTimeout(imgTap.timer); imgTap = null; Folio.image(src); return; }
              if (imgTap) clearTimeout(imgTap.timer);
              imgTap = { src: src, t: Date.now(), timer: setTimeout(function () { imgTap = null; Folio.toggle(); }, 300) };
              return;
            }
          }
        }
        el = el.parentNode;
      }
      if (SHEET) { Folio.toggle(); return; }
      // tap zones: 0 = left back / right forward, 1 = both sides forward, 2 = left forward / right back
      if (center) Folio.toggle();
      else if (x < 0.27) { if (P.tap === 0) F.prev(); else F.next(); }
      else { if (P.tap === 2) F.prev(); else F.next(); }
    }
  }, { passive: true });

  function hasSelection() {
    var s = window.getSelection && window.getSelection();
    return !!(s && !s.isCollapsed && String(s).length > 0);
  }

  // links: footnotes pop up; in-document (#id) jumps are handled here so the paged layout isn't scrolled
  document.addEventListener('click', function (e) {
    var el = e.target;
    while (el && el !== document && !(el.tagName && el.tagName.toLowerCase() === 'a')) el = el.parentNode;
    if (!el || el === document || insidePop(el)) return;
    var href = el.getAttribute('href') || '';
    if (!href) return;
    if (tryFootnote(el)) { e.preventDefault(); return; }
    var u;
    try { u = new URL(href, location.href); } catch (x) { return; }
    if (u.origin === location.origin && u.pathname === location.pathname) {
      e.preventDefault();
      if (u.hash) { var to = dec(u.hash.substring(1)); if (findAnchor(to)) leaving(); goAnchor(to); }
    }
  }, true);
})();
