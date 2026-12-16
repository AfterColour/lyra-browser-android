(function (C) {
  if (window.__lyraDark || (location.protocol !== 'http:' && location.protocol !== 'https:')) return;
  var h = location.hostname.toLowerCase();
  if (h.indexOf('www.') === 0) h = h.slice(4);
  var want = Object.prototype.hasOwnProperty.call(C.sites, h) ? !!C.sites[h] : !!C.all;
  var KEEP = 'data-lyra-dark-keep', ICON = 'data-lyra-dark-icon';
  // The root gets invert(a) and a half turn of hue: text and backgrounds swap, colours keep their
  // hue. invert(a) is contrast(1 - 2a), so media get its inverse first, which restores them
  // exactly (apart from the darkest and lightest few percent).
  var back = 'filter:hue-rotate(180deg) invert(1) contrast(1.25)!important';
  var media = 'img:not([' + ICON + ']),video,canvas,embed,object,[' + KEEP + '],' +
    'iframe[src*="youtube"],iframe[src*="youtu.be"],iframe[src*="vimeo"],iframe[src*="player"],' +
    'iframe[src*="/maps"],iframe[src*="video"]';
  var css = '@media screen{html{filter:invert(.9) hue-rotate(180deg)!important}' +
    media + '{' + back + '}' +
    '[' + KEEP + '] img,[' + KEEP + '] video,[' + KEEP + '] canvas,[' + KEEP + '] [' + KEEP + ']{filter:none!important}}';
  var style = null, active = false, native = false, bg = '';

  function put(withBg) {
    if (!style) { style = document.createElement('style'); style.id = '__lyra_dark'; }
    // (zero specificity: a page's own html background still wins)
    style.textContent = css + (withBg && bg ? '@media screen{:where(html){background-color:' + bg + '}}' : '');
    if (!style.isConnected) {
      var p = document.head || document.documentElement;
      p.insertBefore(style, p.firstChild);
    }
  }
  function drop() { if (style && style.isConnected) style.remove(); }

  var probe = null;
  function lum(c) {
    if (!c) return -1;
    if (c.indexOf('rgb') !== 0) {             // oklch(), color(): let a canvas turn it into rgb
      try {
        probe = probe || document.createElement('canvas').getContext('2d');
        probe.clearRect(0, 0, 1, 1); probe.fillStyle = '#0000'; probe.fillStyle = c; probe.fillRect(0, 0, 1, 1);
        var d = probe.getImageData(0, 0, 1, 1).data;
        c = 'rgba(' + d[0] + ',' + d[1] + ',' + d[2] + ',' + d[3] / 255 + ')';
      } catch (e) { return -1; }
    }
    var m = c.match(/[\d.]+/g);
    if (!m || m.length < 3 || (m.length > 3 && +m[3] < 0.5)) return -1;   // (see-through)
    return (0.2126 * m[0] + 0.7152 * m[1] + 0.0722 * m[2]) / 255;
  }
  function bgOf(el) {
    for (; el && el.nodeType === 1; el = el.parentElement) {
      var l = lum(getComputedStyle(el).backgroundColor);
      if (l >= 0) return l;
    }
    return -1;
  }
  // The page's color scheme: the root's own, or the one its meta tag names (a text file, as the
  // engine builds it, has nothing else).
  function scheme(root) {
    var s = getComputedStyle(root).colorScheme || 'normal';
    if (s !== 'normal') return s;
    var m = document.querySelector('meta[name="color-scheme" i]');
    return (m && m.content || '').toLowerCase();
  }
  // Is the page dark by itself? Measured without Lyra's own background rule.
  function measure() {
    if (style && style.isConnected) put(false);
    var root = document.documentElement, body = document.body;
    var rootBg = getComputedStyle(root).backgroundColor, bodyBg = body ? getComputedStyle(body).backgroundColor : '';
    var l = lum(rootBg);
    if (l < 0) l = lum(bodyBg);
    if (l < 0)                                // the canvas: dark when the page takes the dark scheme
      l = /dark/.test(scheme(root)) && matchMedia('(prefers-color-scheme: dark)').matches ? 0 : 1;
    // What fills the window can differ from html and body (an app's own panels): five points vote.
    var dark = 0, pts = [[.5, .5], [.5, .25], [.5, .75], [.25, .5], [.75, .5]];
    for (var i = 0; i < pts.length; i++) {
      var e = document.elementFromPoint(innerWidth * pts[i][0], innerHeight * pts[i][1]);
      var v = e ? bgOf(e) : -1;
      if ((v >= 0 ? v : l) < 0.4) dark++;
    }
    native = dark >= 3;
    // The canvas is painted outside the filter: html needs a colour of its own to be turned dark.
    bg = lum(rootBg) >= 0 ? '' : lum(bodyBg) >= 0 ? bodyBg : '#fff';
  }
  function check() {
    if (!want || document.fullscreenElement || document.webkitFullscreenElement) { drop(); active = false; return; }
    if (!document.body) return;
    measure();
    active = !native;
    if (active) put(true); else drop();
  }

  // Pictures painted as backgrounds (large ones: small ones are icons and stay with the page), and
  // small or SVG images (icons, which read better turned with the page).
  function mark(el) {
    var tag = el.tagName;
    if (tag === 'IMG') {
      var w = el.width, ht = el.height;
      if ((w && ht && w <= 24 && ht <= 24) || /\.svg(\?|#|$)/i.test(el.currentSrc || el.src || '')) el.setAttribute(ICON, '');
      else if (el.hasAttribute(ICON)) el.removeAttribute(ICON);
      return;
    }
    if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'LINK' || tag === 'META' || el.hasAttribute(KEEP)) return;
    var b = getComputedStyle(el).backgroundImage;
    if (b && b.indexOf('url(') >= 0) {
      var r = el.getBoundingClientRect();
      if (r.width > 40 && r.height > 40) el.setAttribute(KEEP, '');
    }
  }
  function scan(root) {
    if (!active || !root) return;
    if (root.nodeType === 1) mark(root);
    var list = root.querySelectorAll ? root.querySelectorAll('*') : [];
    for (var i = 0, n = Math.min(list.length, 4000); i < n; i++) mark(list[i]);
  }
  var added = [], addTimer = 0, recheckTimer = 0;
  function recheck() { clearTimeout(recheckTimer); recheckTimer = setTimeout(function () { check(); scan(document); }, 120); }
  new MutationObserver(function (records) {
    for (var i = 0; i < records.length; i++) {
      var r = records[i];
      if (r.type === 'attributes') { recheck(); continue; }      // a theme switch on html or body
      for (var k = 0; k < r.addedNodes.length; k++) if (r.addedNodes[k].nodeType === 1) added.push(r.addedNodes[k]);
    }
    if (added.length && !addTimer) addTimer = setTimeout(function () {
      var list = added; added = []; addTimer = 0;
      if (style && active && !style.isConnected) put(true);     // a page that rebuilt its head
      for (var j = 0; j < list.length && j < 400; j++) if (list[j].isConnected) scan(list[j]);
    }, 400);
  }).observe(document.documentElement, { childList: true, subtree: true });
  var themeWatch = new MutationObserver(function () { recheck(); });
  themeWatch.observe(document.documentElement, { attributes: true, attributeFilter: ['class', 'style', 'data-theme', 'data-color-mode', 'data-bs-theme', 'data-darkreader-scheme'] });

  function firstFrame() {
    if (!document.body) { requestAnimationFrame(firstFrame); return; }
    themeWatch.observe(document.body, { attributes: true, attributeFilter: ['class', 'style', 'data-theme'] });
    check(); scan(document);
  }
  if (want) put(false);                      // from the first paint on, no white flash
  requestAnimationFrame(firstFrame);
  document.addEventListener('DOMContentLoaded', function () { check(); scan(document); });
  addEventListener('load', function () {
    check(); scan(document);
    setTimeout(recheck, 1500); setTimeout(recheck, 4000);
  });
  document.addEventListener('load', function (e) {          // images and style sheets (capture)
    var t = e.target;
    if (t && t.tagName === 'IMG') { if (active) mark(t); }
    else if (t && t.tagName === 'LINK') recheck();
  }, true);
  document.addEventListener('fullscreenchange', check);
  document.addEventListener('webkitfullscreenchange', check);
  try { matchMedia('(prefers-color-scheme: dark)').addEventListener('change', recheck); } catch (e) {}

  Object.defineProperty(window, '__lyraDark', { value: function (v) {
    want = !!v;
    check(); scan(document);
    return !want ? 'off' : active ? 'on' : native ? 'native' : 'off';
  } });
})(%CONF%);
