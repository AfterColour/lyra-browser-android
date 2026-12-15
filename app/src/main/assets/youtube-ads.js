(function () {
  var host = location.hostname;
  if (!/(^|\.)youtube(-nocookie)?\.com$/.test(host)) return;
  var allowed = %ALLOWED%;
  for (var i = 0; i < allowed.length; i++) if (host === allowed[i] || host.endsWith('.' + allowed[i])) return;
  if (window.__lyraYtAds) return;
  window.__lyraYtAds = 1;
  // The player is told there are no ads (what uBlock's json-prune does).
  var KEYS = ['adPlacements', 'playerAds', 'adSlots', 'adBreakHeartbeatParams'];
  function prune(o) {
    try {
      if (!o || typeof o !== 'object') return o;
      for (var k = 0; k < KEYS.length; k++) if (KEYS[k] in o) delete o[KEYS[k]];
      if (o.playerResponse && typeof o.playerResponse === 'object') prune(o.playerResponse);
      if (Array.isArray(o)) for (var j = 0; j < o.length; j++) if (o[j] && o[j].playerResponse) prune(o[j].playerResponse);
    } catch (e) {}
    return o;
  }
  var parse = JSON.parse;
  JSON.parse = function () { return prune(parse.apply(this, arguments)); };
  var json = Response.prototype.json;
  Response.prototype.json = function () { return json.apply(this, arguments).then(prune); };
  var initial;
  try {
    Object.defineProperty(window, 'ytInitialPlayerResponse', { configurable: true,
      get: function () { return initial; }, set: function (v) { initial = prune(v); } });
  } catch (e) {}
  // An ad that still starts is muted, run to its end and skipped.
  var wasMuted = null;
  setInterval(function () {
    var p = document.querySelector('#movie_player') || document.querySelector('.html5-video-player');
    var v = p && p.querySelector('video');
    if (!v) return;
    if (p.classList.contains('ad-showing') || p.classList.contains('ad-interrupting')) {
      if (wasMuted === null) wasMuted = v.muted;
      v.muted = true;
      if (isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.3) v.currentTime = v.duration - 0.1;
      var b = p.querySelector('.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-ad-skip-button-slot button');
      if (b) b.click();
    } else if (wasMuted !== null) {
      v.muted = wasMuted;
      wasMuted = null;
    }
  }, 300);
})();
