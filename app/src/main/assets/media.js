// Tells Lyra about the video or the sound that this frame plays, and does what the user wants with it from outside of
// the page. It runs in a world of its own, in all frames, and the page sees nothing of it but its effects.
(() => {
  const bridge = window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.lyraMedia;
  if (!bridge || globalThis.lyraMedia) return;
  const id = Math.random().toString(36).slice(2) + Date.now().toString(36);
  const isTop = parent === window;
  const post = (message) => bridge.postMessage(JSON.stringify({ id, top: isTop, url: location.href, ...message })).catch(() => null);

  const known = new Set();
  let current = null;
  /** The speed that the user chose here, for what the page plays next. */
  let speed = 1;
  let timer = 0;

  const area = (m) => { const r = m.getBoundingClientRect(); return r.width * r.height; };
  const sounds = (m) => !m.muted && m.volume > 0;
  const plays = (m) => !m.paused && !m.ended;
  const isVideo = (m) => m.tagName === 'VIDEO' && m.videoWidth > 0;

  function meet(m) {
    if (known.has(m)) return;
    known.add(m);
    for (const type of ['play', 'playing', 'pause', 'ended', 'emptied', 'seeked', 'ratechange', 'volumechange', 'durationchange', 'resize', 'loadedmetadata'])
      m.addEventListener(type, changed);
    m.addEventListener('loadedmetadata', () => { if (speed !== 1 && m.playbackRate === 1) m.playbackRate = speed; });
  }

  // Media events do not leave the shadow tree that they happen in, so that some players have to be looked for.
  function look(root = document) {
    for (const m of root.querySelectorAll('video, audio')) meet(m);
    for (const e of root.querySelectorAll('*')) if (e.shadowRoot) look(e.shadowRoot);
    changed();
  }

  function choose() {
    for (const m of known) if (!m.isConnected && m.paused) known.delete(m);
    const rank = (m) => (plays(m) ? 4 : 0) + (sounds(m) ? 2 : 0) + (m === current ? 1 : 0);
    let best = null;
    for (const m of known) {
      if (m.readyState < 1) continue;
      const by = best ? rank(m) - rank(best) : 1;
      if (by > 0 || (by === 0 && area(m) > area(best))) best = m;
    }
    return best;
  }

  function changed() {
    if (!timer) timer = setTimeout(tell, 80);
  }

  let told = false;
  function tell() {
    clearTimeout(timer);
    timer = 0;
    current = choose();
    if (filled && current && current !== filled.element && isVideo(current) && plays(current)) fill(current);
    if (!current) {
      if (told) post({ op: 'gone' });
      told = false;
      return;
    }
    told = true;
    const m = current, v = window.visualViewport, r = m.getBoundingClientRect();
    post({ op: 'state', video: isVideo(m), playing: plays(m), sound: sounds(m) && !m.srcObject, call: !!m.srcObject && sounds(m), time: m.currentTime,
      duration: isFinite(m.duration) ? m.duration : -1, speed: m.playbackRate, width: m.videoWidth || 0, height: m.videoHeight || 0,
      size: Math.min(r.width, r.height * 16 / 9), full: !!document.fullscreenElement,
      at: isTop ? [(r.left - v.offsetLeft) / v.width, (r.top - v.offsetTop) / v.height, (r.right - v.offsetLeft) / v.width, (r.bottom - v.offsetTop) / v.height] : null });
    listen();
  }

  let listening = false;
  async function listen() {
    if (listening) return;
    listening = true;
    for (let words; (words = await post({ op: 'wait' }));) for (const word of JSON.parse(words)) run(word);
    listening = false;
  }

  function run({ op, value }) {
    const m = current;
    if (op === 'fill') {
      if (!m) return;
      fill(m);
      if (!isTop) parent.postMessage({ lyraFill: value }, '*');
    } else if (op === 'unfill') release();
    else if (!m) return;
    else if (op === 'play') m.play().catch(changed);
    else if (op === 'pause') { for (const other of known) if (plays(other)) other.pause(); }
    else if (op === 'by') m.currentTime = Math.max(0, Math.min(isFinite(m.duration) ? m.duration - 0.1 : Infinity, m.currentTime + value));
    else if (op === 'to') m.currentTime = value;
    else if (op === 'speed') {
      speed = value;
      m.preservesPitch = true;
      m.playbackRate = value;
    }
  }

  // ---- alone in the window: the small one over other apps shows the page, in which nothing but the video is to be seen

  const STYLE = `[data-lyra-alone] { display: block !important; position: fixed !important; inset: 0 !important; width: 100% !important;
    height: 100% !important; min-width: 0 !important; min-height: 0 !important; max-width: none !important; max-height: none !important; margin: 0 !important;
    padding: 0 !important; border: 0 !important; border-radius: 0 !important; transform: none !important; translate: none !important; scale: none !important;
    clip-path: none !important; opacity: 1 !important; visibility: visible !important; object-fit: contain !important; background: #000 !important; }`;
  let filled = null;

  /** Has the element cover the page. The top layer lifts it out of whatever it is in. */
  function fill(element) {
    release();
    filled = { element, undo: () => {} };
    if (document.fullscreenElement === element) return;
    const root = element.getRootNode(), popover = element.getAttribute('popover'), controls = element.controls;
    const sheet = new CSSStyleSheet();
    sheet.replaceSync(STYLE);
    root.adoptedStyleSheets = [...root.adoptedStyleSheets, sheet];
    element.setAttribute('data-lyra-alone', '');
    element.setAttribute('popover', 'manual');
    if (controls) element.controls = false;
    try { element.showPopover(); } catch (e) {}
    filled.undo = () => {
      try { element.hidePopover(); } catch (e) {}
      if (popover === null) element.removeAttribute('popover'); else element.setAttribute('popover', popover);
      element.removeAttribute('data-lyra-alone');
      if (controls) element.controls = true;
      root.adoptedStyleSheets = root.adoptedStyleSheets.filter((other) => other !== sheet);
    };
  }

  function release() {
    if (filled) filled.undo();
    filled = null;
  }

  function frames(root = document) {
    const found = [...root.querySelectorAll('iframe')];
    for (const e of root.querySelectorAll('*')) if (e.shadowRoot) found.push(...frames(e.shadowRoot));
    return found;
  }

  // A frame whose video is to be alone asks the one that it is in for all of its room.
  addEventListener('message', async (event) => {
    const word = event.data && event.data.lyraFill;
    if (typeof word !== 'string') return;
    event.stopImmediatePropagation();
    const frame = frames().find((it) => it.contentWindow === event.source);
    if (!frame || (await post({ op: 'mayFill', word })) !== 'yes') return;
    fill(frame);
    if (!isTop) parent.postMessage({ lyraFill: word }, '*');
    listen();
  }, true);

  // ---- where the media is

  for (const type of ['play', 'loadedmetadata'])
    document.addEventListener(type, (event) => { if (event.target instanceof HTMLMediaElement) { meet(event.target); changed(); } }, true);
  document.addEventListener('fullscreenchange', () => {
    // It was alone by itself until now.
    if (filled && filled.element !== document.fullscreenElement && !filled.element.hasAttribute('data-lyra-alone')) fill(filled.element);
    if (current) changed();
  }, true);
  // Where the video is on the screen is asked for as the window shrinks into it.
  let moved = 0;
  const move = () => { if (!current || !plays(current)) return; clearTimeout(moved); moved = setTimeout(tell, 250); };
  if (isTop) {
    addEventListener('scroll', move, { passive: true, capture: true });
    addEventListener('resize', move);
  }
  addEventListener('pagehide', () => { if (told) post({ op: 'gone' }); told = false; });
  addEventListener('pageshow', (event) => { if (event.persisted && current) changed(); });
  globalThis.lyraMedia = { look };
})();
