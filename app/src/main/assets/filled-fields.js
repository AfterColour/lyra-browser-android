(function () {
  // WebKit writes black in a field that it filled in, but leaves the field itself dark on a dark
  // page: such a field gets the light colors as a whole.
  var sheet;
  addEventListener('focusin', function (e) {
    var el = e.composedPath()[0];
    if (!el || el.tagName !== 'INPUT') return;
    try {
      if (!sheet) { sheet = new CSSStyleSheet(); sheet.replaceSync('input:autofill{color-scheme:light!important}'); }
      var root = el.getRootNode();
      if (root.adoptedStyleSheets.indexOf(sheet) < 0) root.adoptedStyleSheets = root.adoptedStyleSheets.concat(sheet);
    } catch (_) {}
  }, true);
})();
