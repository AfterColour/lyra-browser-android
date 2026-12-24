// Selects text for Lyra, which draws the handles and the menu: the engine leaves both to the app. It runs in a world of its
// own in the main frame and reaches into the frames of the same site. All places are parts of what is seen of the page.
(() => {
  const bridge = window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.lyraSelect;
  if (!bridge || globalThis.lyraSelect) return;
  /** The document with the selection. It is null when there is none that Lyra has made. */
  let doc = null;
  /** The field that the user holds the finger on, if the selection is in one. */
  let field = null;
  let pending = null;
  let entered = 0;
  /** While a handle is dragged: the end that stays, and where the finger is. */
  let held = null;
  let quiet = 0;
  let hidden = false;
  let timer = 0;
  const met = new WeakSet();

  const post = (state) => { bridge.postMessage(JSON.stringify(state)).catch(() => null); };
  const isField = (e) => e && (e.tagName === 'TEXTAREA' || (e.tagName === 'INPUT' && /^(text|search|url|tel|email|password|number)$/.test(e.type)));
  const hostOf = (e) => { for (let n = e; n; n = n.parentNode || n.host) if (n.nodeType === 1 && n.isContentEditable) return n; return null; };

  /** Where the frame with the document is in the page. */
  function shiftOf(d) {
    let x = 0, y = 0;
    for (let w = d.defaultView; w && w !== window; w = w.parent) {
      const f = w.frameElement;
      if (!f) break;
      const r = f.getBoundingClientRect();
      x += r.left + f.clientLeft;
      y += r.top + f.clientTop;
    }
    return [x, y];
  }

  const seen = () => window.visualViewport;
  const toPage = (x, y) => [seen().offsetLeft + x * seen().width, seen().offsetTop + y * seen().height];
  const part = (x, y) => [(x - seen().offsetLeft) / seen().width, (y - seen().offsetTop) / seen().height];

  /** The innermost element at a point of the page, with its document and the point in there. */
  function find(x, y) {
    let d = document, e = null;
    for (let i = 0, root = d; i < 20 && root; i++) {
      const f = root.elementFromPoint(x, y);
      if (!f || f === e) break;
      e = f;
      let inner = null;
      if (f.tagName === 'IFRAME' || f.tagName === 'FRAME') try { inner = f.contentDocument; } catch (_) {}
      if (inner) {
        const r = f.getBoundingClientRect();
        x -= r.left + f.clientLeft;
        y -= r.top + f.clientTop;
        d = root = inner;
      } else root = f.shadowRoot;
    }
    return { d, e, x, y };
  }

  function wordAt(node, offset) {
    const text = node.data;
    if (globalThis.Intl && Intl.Segmenter) {
      // Not a whole book for one word.
      const from = Math.max(0, offset - 200);
      let before = null;
      for (const s of new Intl.Segmenter(undefined, { granularity: 'word' }).segment(text.slice(from, offset + 200))) {
        const start = from + s.index, end = start + s.segment.length;
        if (s.isWordLike && start <= offset && offset < end) return [start, end];
        if (s.isWordLike && end === offset) before = [start, end];
        if (start > offset) break;
      }
      return before;
    }
    let a = offset, b = offset;
    while (a > 0 && /[\p{L}\p{N}_]/u.test(text[a - 1])) a--;
    while (b < text.length && /[\p{L}\p{N}_]/u.test(text[b])) b++;
    return a < b ? [a, b] : null;
  }

  /** The place of a character at an end of the range: whole selections can have thousands of lines. */
  function edge(range, atStart) {
    const d = range.startContainer.ownerDocument;
    const root = range.commonAncestorContainer;
    const one = d.createRange();
    const place = (node, from, to) => {
      const step = (i) => {
        if (i < from || i >= to) return null;
        one.setStart(node, i);
        one.setEnd(node, i + 1);
        const rects = one.getClientRects();
        const r = rects[atStart ? 0 : rects.length - 1];
        return r && r.height > 0 && (r.width > 0 || /\S/.test(node.data[i])) ? r : null;
      };
      for (let k = 0; k < 200 && k < to - from; k++) {
        const r = step(atStart ? from + k : to - 1 - k);
        if (r) return r;
      }
      return null;
    };
    const walk = d.createTreeWalker(root, 4);
    const nodes = [];
    if (root.nodeType === 3) nodes.push(root);
    else {
      let n = null;
      if (atStart) {
        for (n = walk.nextNode(); n && nodes.length < 300; n = walk.nextNode()) if (range.intersectsNode(n)) nodes.push(n);
      } else {
        while (walk.lastChild()) {}
        for (n = walk.currentNode; n && n !== root && nodes.length < 300; n = walk.previousNode()) if (n.nodeType === 3 && range.intersectsNode(n)) nodes.push(n);
      }
    }
    for (const n of nodes) {
      const r = place(n, n === range.startContainer ? range.startOffset : 0, n === range.endContainer ? range.endOffset : n.length);
      if (r) return r;
    }
    return null;
  }

  function state() {
    if (field) {
      if (!field.isConnected || field.ownerDocument.activeElement !== field) return null;
      const [sx, sy] = shiftOf(field.ownerDocument);
      const r = field.getBoundingClientRect();
      const [left, top] = part(r.left + sx, r.top + sy), [right, bottom] = part(r.right + sx, r.bottom + sy);
      const native = isField(field);
      let some = false;
      if (native) try { some = field.selectionStart !== field.selectionEnd; } catch (_) {}
      else some = !field.ownerDocument.getSelection().isCollapsed;
      return { kind: 'field', some, secret: field.type === 'password', fixed: !!(field.readOnly || field.disabled), filled: native ? field.value.length > 0 : field.textContent.length > 0, left, top, right, bottom };
    }
    if (!doc || !doc.defaultView) return null;
    const s = doc.getSelection();
    if (!s || s.isCollapsed || !s.rangeCount) return null;
    const range = s.getRangeAt(0);
    const a = edge(range, true), b = edge(range, false);
    if (!a || !b) return null;
    const [sx, sy] = shiftOf(doc);
    const [ax, ay] = part(a.left + sx, a.bottom + sy), [bx, by] = part(b.right + sx, b.bottom + sy);
    const top = part(0, a.top + sy)[1];
    return { kind: 'text', ax, ay, bx, by, top, line: b.height / seen().height, framed: doc !== document };
  }

  function tell() {
    clearTimeout(timer);
    timer = 0;
    hidden = false;
    const now = state();
    if (!now) { doc = field = null; }
    post(now || { kind: 'none' });
  }

  // The handles would come after a page that is scrolled, so they are away meanwhile.
  function moved() {
    if (!doc && !field) return;
    if (held) return void tell();
    if (!hidden) post({ kind: 'moving' });
    hidden = true;
    clearTimeout(timer);
    timer = setTimeout(tell, 180);
  }

  function changed() {
    if ((!doc && !field) || held || hidden) return;
    clearTimeout(timer);
    timer = setTimeout(tell, 30);
  }

  function meet(d) {
    if (met.has(d)) return;
    met.add(d);
    d.addEventListener('selectionchange', changed);
    d.addEventListener('focusout', changed, true);
    // A tap beside a frame leaves what is selected in there.
    d.addEventListener('click', () => { if (doc && !held && Date.now() - entered > 500) clear(); }, true);
    // Who types or taps on wants no menu.
    for (const type of ['input', 'click']) d.addEventListener(type, () => { if (field && Date.now() - entered > 500) { field = null; post({ kind: 'none' }); } }, true);
    d.addEventListener('scroll', moved, { capture: true, passive: true });
  }

  function select(d, node, from, to) {
    meet(d);
    doc = d;
    field = null;
    entered = Date.now();
    d.getSelection().setBaseAndExtent(node, from, node, to);
  }

  /** Selects the word at the point. Tells what is there: a text, a field or nothing. */
  function press(px, py) {
    const [x, y] = toPage(px, py);
    const at = find(x, y);
    if (!at.e) return 'none';
    const into = isField(at.e) ? at.e : hostOf(at.e);
    if (into) {
      meet(at.d);
      pending = into;
      return 'field';
    }
    const caret = at.d.caretRangeFromPoint(at.x, at.y);
    const node = caret && caret.startContainer;
    if (!node || node.nodeType !== 3) return 'none';
    const word = wordAt(node, caret.startOffset);
    if (!word) return 'none';
    const range = at.d.createRange();
    range.setStart(node, word[0]);
    range.setEnd(node, word[1]);
    const near = [...range.getClientRects()].some((r) => at.x > r.left - 14 && at.x < r.right + 14 && at.y > r.top - 8 && at.y < r.bottom + 8);
    if (!near) return 'none';
    select(at.d, node, word[0], word[1]);
    // Pages can forbid it, with user-select.
    if (!at.d.getSelection().toString().trim()) { at.d.getSelection().removeAllRanges(); doc = null; return 'none'; }
    tell();
    return 'text';
  }

  /** The end of the touch has put the caret into the field. */
  function enter() {
    if (!pending || pending.ownerDocument.activeElement !== pending) return;
    doc = null;
    field = pending;
    pending = null;
    entered = Date.now();
    tell();
  }

  function grab(atStart) {
    const s = doc && doc.getSelection();
    if (!s || !s.rangeCount) return;
    const r = s.getRangeAt(0);
    held = { node: atStart ? r.endContainer : r.startContainer, offset: atStart ? r.endOffset : r.startOffset, y: .5, x: .5 };
    clearInterval(quiet);
    // Near the edges the page goes on by itself.
    quiet = setInterval(() => {
      const by = held.y < .07 ? held.y - .07 : held.y > .74 ? held.y - .74 : 0;
      if (by) { window.scrollBy(0, by * 220); reach(); }
    }, 30);
  }

  function reach() {
    if (!held || !doc) return;
    const [x, y] = toPage(held.x, held.y);
    const [sx, sy] = shiftOf(doc);
    const caret = doc.caretRangeFromPoint(x - sx, y - sy);
    if (!caret || (caret.startContainer === held.node && caret.startOffset === held.offset)) return;
    if (caret.startContainer.nodeType === 1 && isField(caret.startContainer.childNodes[caret.startOffset])) return;
    const s = doc.getSelection();
    const before = s.rangeCount ? s.getRangeAt(0).cloneRange() : null;
    s.setBaseAndExtent(held.node, held.offset, caret.startContainer, caret.startOffset);
    // Between two blocks there may be nothing to select.
    if (s.isCollapsed && before) { s.removeAllRanges(); s.addRange(before); }
    tell();
  }

  function drag(x, y) {
    if (!held) return;
    held.x = x;
    held.y = y;
    reach();
  }

  function release() {
    clearInterval(quiet);
    held = null;
    tell();
  }

  function text() {
    if (field && isField(field)) { try { return field.value.slice(field.selectionStart, field.selectionEnd); } catch (_) { return ''; } }
    const d = field ? field.ownerDocument : doc;
    return d ? d.getSelection().toString() : '';
  }

  function all() {
    if (field && isField(field)) field.select();
    else if (field) field.ownerDocument.getSelection().selectAllChildren(field);
    else if (doc) doc.getSelection().selectAllChildren(doc.body);
    tell();
  }

  /** Selects the word at the caret of the field. */
  function word() {
    if (!field) return;
    if (isField(field)) {
      try {
        const w = wordAt({ data: field.value }, field.selectionStart);
        if (w) field.setSelectionRange(w[0], w[1]); else field.select();
      } catch (_) { field.select(); }
    } else {
      const s = field.ownerDocument.getSelection();
      s.modify('move', 'backward', 'word');
      s.modify('extend', 'forward', 'word');
    }
    tell();
  }

  /** Puts the text in the place of what is selected in the field. The page can undo it and hears of it as of typing. */
  function put(value) {
    if (!field) return;
    if (value === '') field.ownerDocument.execCommand('delete');
    else field.ownerDocument.execCommand('insertText', false, value);
    clear();
  }

  function clear() {
    if (doc) doc.getSelection().removeAllRanges();
    doc = field = null;
    post({ kind: 'none' });
  }

  /** The selected text, if the point is on it. */
  function holds(px, py) {
    const s = doc && doc.getSelection();
    if (!s || s.isCollapsed || !s.rangeCount) return '';
    const [x, y] = toPage(px, py), [sx, sy] = shiftOf(doc);
    for (const r of s.getRangeAt(0).getClientRects()) if (x - sx >= r.left - 6 && x - sx <= r.right + 6 && y - sy >= r.top - 4 && y - sy <= r.bottom + 4) return s.toString().trim();
    return '';
  }

  /** The element that hears of what is dragged over it. */
  let over_ = null;
  const accepts = (e) => {
    const input = e.closest('input[type=file]') || (e.closest('label') || {}).control;
    return input && input.type === 'file' && !input.disabled ? input : null;
  };
  const writes = (e) => {
    if (isField(e)) return e.readOnly || e.disabled ? null : e;
    let host = hostOf(e);
    while (host && host.parentElement && host.parentElement.isContentEditable) host = host.parentElement;
    return host;
  };
  function send(type, at, data) {
    const w = at.d.defaultView;
    const event = new w.DragEvent(type, { bubbles: true, cancelable: type !== 'dragleave', composed: true, view: w, clientX: at.x, clientY: at.y, dataTransfer: data });
    return !at.e.dispatchEvent(event);
  }
  // What it is stays unknown to a page that it only passes.
  function hint(w, files, texts) {
    const data = new w.DataTransfer();
    if (texts) data.setData('text/plain', '');
    if (files) data.items.add(new w.File([], ''));
    return data;
  }

  /** Something is dragged to the point. Tells where the field is that takes it. */
  function over(px, py, files, texts) {
    const at = find(...toPage(px, py));
    if (!at.e) { out(); return ''; }
    const data = hint(at.d.defaultView, files, texts);
    if (!over_ || over_.e !== at.e) { out(); send('dragenter', at, data); }
    over_ = at;
    send('dragover', at, data);
    const field = files && accepts(at.e) || writes(at.e);
    if (!field) return '';
    const seenOne = field.type === 'file' && !field.getClientRects().length ? field.closest('label') || at.e : field;
    const r = seenOne.getBoundingClientRect(), [sx, sy] = shiftOf(at.d);
    return JSON.stringify([...part(r.left + sx, r.top + sy), ...part(r.right + sx, r.bottom + sy)]);
  }

  function out() {
    if (over_ && over_.e.isConnected && over_.d.defaultView) send('dragleave', over_, hint(over_.d.defaultView, false, true));
    over_ = null;
  }

  function drop(px, py, what, given) {
    const at = find(...toPage(px, py));
    out();
    if (!at.e) return 'none';
    const w = at.d.defaultView, data = new w.DataTransfer();
    const files = Object.keys(given).sort().map((k) => {
      const f = given[k];
      const text = atob(f.data), bytes = new Uint8Array(text.length);
      for (let i = 0; i < text.length; i++) bytes[i] = text.charCodeAt(i);
      return new w.File([bytes], f.name, { type: f.type });
    });
    const make = (tag, attributes, text) => {
      const e = document.implementation.createHTMLDocument('').createElement(tag);
      for (const k in attributes) e.setAttribute(k, attributes[k]);
      if (text) e.textContent = text;
      return e.outerHTML;
    };
    const url = what.link || what.picture;
    const plain = url || what.text;
    const html = what.picture ? make('img', { src: what.picture }) : what.link ? make('a', { href: what.link }, what.text || what.link) : '';
    if (plain) data.setData('text/plain', plain);
    if (url) data.setData('text/uri-list', url);
    if (html) data.setData('text/html', html);
    for (const f of files) data.items.add(f);
    send('dragenter', at, data);
    send('dragover', at, data);
    if (send('drop', at, data)) return 'taken';
    const input = files.length ? accepts(at.e) : null;
    if (input) {
      if (files.length > 1 && !input.multiple) { data.items.clear(); data.items.add(files[0]); }
      input.files = data.files;
      for (const type of ['input', 'change']) input.dispatchEvent(new w.Event(type, { bubbles: true, composed: true }));
      return 'taken';
    }
    const field = writes(at.e);
    if (!field) return 'none';
    const isPlain = isField(field) || field.contentEditable === 'plaintext-only';
    if (!plain) return 'none';
    const spot = at.d.caretPositionFromPoint ? at.d.caretPositionFromPoint(at.x, at.y) : null;
    const caret = at.d.caretRangeFromPoint(at.x, at.y);
    field.focus({ preventScroll: true });
    if (isField(field)) {
      try { const n = spot && spot.offsetNode === field ? spot.offset : field.value.length; field.setSelectionRange(n, n); } catch (_) {}
    } else if (caret && field.contains(caret.startContainer)) {
      const s = at.d.getSelection();
      s.removeAllRanges();
      s.addRange(caret);
    }
    const done = html && !isPlain ? at.d.execCommand('insertHTML', false, html) : at.d.execCommand('insertText', false, plain);
    return done ? 'taken' : 'none';
  }

  const words = (s) => s.trim().split(/\s+/).filter(Boolean);
  const escape = (s) => encodeURIComponent(s).replace(/-/g, '%2D');
  const flat = (s) => s.replace(/\s+/g, ' ').trim().toLowerCase();

  /** The address of the page with the selected text, which browsers go to and mark: see the draft "Text Fragments". */
  function link() {
    const base = location.href.replace(/:~:.*$/, '');
    const plain = base.replace(/#$/, '');
    if (!doc || doc !== document) return plain;
    const s = doc.getSelection();
    if (!s.rangeCount) return plain;
    const range = s.getRangeAt(0).cloneRange();
    // Only whole words are found.
    const isWord = (c) => c && /[\p{L}\p{N}_]/u.test(c);
    let n = range.startContainer, i = range.startOffset;
    if (n.nodeType === 3 && isWord(n.data[i])) { while (i > 0 && isWord(n.data[i - 1])) i--; range.setStart(n, i); }
    n = range.endContainer;
    i = range.endOffset;
    if (n.nodeType === 3 && isWord(n.data[i - 1])) { while (i < n.length && isWord(n.data[i])) i++; range.setEnd(n, i); }
    s.removeAllRanges();
    s.addRange(range);
    const chosen = s.toString();
    const lines = chosen.split('\n').map((l) => l.replace(/\s+/g, ' ').trim()).filter(Boolean);
    if (!lines.length) return plain;
    let start = lines[0], end = '';
    if (lines.length > 1 || start.length > 160) {
      const first = words(lines[0]), last = words(lines[lines.length - 1]);
      start = first.slice(0, lines.length > 1 ? 6 : Math.min(6, first.length >> 1)).join(' ');
      end = last.slice(-(lines.length > 1 ? 6 : Math.min(6, first.length >> 1))).join(' ');
    }
    let before = '', after = '';
    const whole = flat(document.body.innerText), wanted = flat(start);
    if (whole.indexOf(wanted) !== whole.lastIndexOf(wanted)) {
      const around = (back) => {
        s.removeAllRanges();
        s.addRange(range);
        if (back) s.collapseToStart(); else s.collapseToEnd();
        s.modify('extend', back ? 'backward' : 'forward', 'paragraphboundary');
        const found = words(s.toString().split('\n').filter((l) => l.trim())[0] || '');
        return (back ? found.slice(-4) : found.slice(0, 4)).join(' ');
      };
      before = around(true);
      after = around(false);
    }
    s.removeAllRanges();
    s.addRange(range);
    return plain + (plain.includes('#') ? '' : '#') + ':~:text=' + (before ? escape(before) + '-,' : '') + escape(start) + (end ? ',' + escape(end) : '') + (after ? ',-' + escape(after) : '');
  }

  meet(document);
  for (const type of ['scroll', 'resize']) seen().addEventListener(type, moved);
  addEventListener('pagehide', () => { if (doc || field) { doc = field = null; post({ kind: 'none' }); } });
  globalThis.lyraSelect = { press, enter, grab, drag, release, text, all, word, put, clear, link, holds, over, out, drop };
})();
