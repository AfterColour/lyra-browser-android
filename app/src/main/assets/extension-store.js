// Puts "Add to Lyra" in place of the install button of the Chrome Web Store and of Firefox's add-ons, as in Lyra for Windows.
(() => {
  if (window.top !== window || window.__lyraStore) return;
  window.__lyraStore = true;
  const LABEL = "%INSTALL%", WAIT = "%WAIT%";
  let host = null, button = null, label = null, hidden = null, mode = "";
  const target = () => {
    const h = location.hostname, p = location.pathname;
    let m;
    if (h === "chromewebstore.google.com" && (m = p.match(/^\/detail\/(?:[^/]+\/)?([a-p]{32})(?:[/?]|$)/))) return { store: "cws", id: m[1] };
    if (h === "chrome.google.com" && (m = p.match(/^\/webstore\/detail\/(?:[^/]+\/)?([a-p]{32})(?:[/?]|$)/))) return { store: "cws", id: m[1] };
    if (h === "addons.mozilla.org" && (m = p.match(/^\/(?:[^/]+\/)?(?:firefox|android)\/addon\/([^/]+)/))) return { store: "amo", id: decodeURIComponent(m[1]) };
    return null;
  };
  // The store's install button (its outermost wrapper), or null.
  const storeButton = () => {
    if (location.hostname === "chromewebstore.google.com") {
      // (the store keeps the pages shown before in the document, hidden: the title on screen, and
      // the nearest install button after it)
      const isInstall = (b) => b.querySelector('span[jsname="V67aGc"]') && !b.querySelector("svg");
      for (const title of document.querySelectorAll("h1")) {
        if (!title.getClientRects().length) continue;
        for (let up = title.parentElement; up && up !== document.body; up = up.parentElement) {
          for (const b of up.querySelectorAll("button"))
            if ((title.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING) && isInstall(b))
              return b.closest("[data-is-touch-wrapper]") || b;
        }
      }
      return null;
    }
    if (location.hostname === "addons.mozilla.org")
      return document.querySelector(".GetFirefoxButton, .AMInstallButton");
    return null;
  };
  const make = () => {
    host = document.createElement("lyra-store-button");
    const root = host.attachShadow({ mode: "closed" });
    const css = 'button{font:600 14px/1 "Segoe UI Variable Text","Segoe UI",system-ui,sans-serif;color:#fff;' +
      "background:linear-gradient(135deg,#8b5cf6,#6d28d9);border:0;border-radius:999px;cursor:pointer;" +
      "display:flex;align-items:center;gap:9px;white-space:nowrap;transition:transform .15s,box-shadow .15s,opacity .15s}" +
      ":host(.float) button{padding:13px 22px 13px 18px;box-shadow:0 6px 24px rgba(76,29,149,.45),0 1px 3px rgba(0,0,0,.3)}" +
      ":host(.float) button:hover{transform:translateY(-1px);box-shadow:0 10px 30px rgba(76,29,149,.55),0 1px 3px rgba(0,0,0,.3)}" +
      ":host(.inline) button{height:40px;padding:0 22px 0 16px;box-shadow:0 2px 10px -2px rgba(76,29,149,.5)}" +
      ":host(.inline) button:hover{box-shadow:0 4px 16px -2px rgba(76,29,149,.65);filter:brightness(1.06)}" +
      "button:active{transform:none}button[disabled]{opacity:.75;cursor:default}svg{width:18px;height:18px;flex:none}";
    // A constructed style sheet: a site's CSP (addons.mozilla.org) blocks <style> elements, also in a
    // shadow root, but not these.
    let styled = false;
    try {
      const sheet = new CSSStyleSheet();
      sheet.replaceSync(css);
      root.adoptedStyleSheets = [sheet];
      styled = true;
    } catch (e) {}
    const style = document.createElement("style");
    style.textContent = css;
    button = document.createElement("button");
    const NS = "http://www.w3.org/2000/svg";
    const svg = document.createElementNS(NS, "svg");
    svg.setAttribute("viewBox", "0 0 24 24");
    for (const [k, v] of [["fill", "none"], ["stroke", "currentColor"], ["stroke-width", "2"], ["stroke-linecap", "round"], ["stroke-linejoin", "round"]]) svg.setAttribute(k, v);
    for (const d of ["M12 4v11", "m7 10 5 5 5-5", "M5 20h14"]) { const p = document.createElementNS(NS, "path"); p.setAttribute("d", d); svg.appendChild(p); }
    label = document.createElement("span");
    label.textContent = LABEL;
    button.append(svg, label);
    button.addEventListener("click", (e) => {
      e.preventDefault();
      e.stopPropagation();
      const t = target();
      if (!t || button.disabled) return;
      button.disabled = true;
      label.textContent = WAIT;
      window.webkit.messageHandlers.lyraStore.postMessage(JSON.stringify(t));
      setTimeout(() => { button.disabled = false; label.textContent = LABEL; }, 5000);
    });
    if (styled) root.append(button);
    else root.append(style, button);
  };
  const setMode = (m) => {
    if (mode === m) return;
    mode = m;
    host.className = m;
    host.style.cssText = m === "inline"
      ? "all:initial;display:inline-flex;vertical-align:middle;margin:0"
      : "all:initial;position:fixed;right:16px;bottom:110px;z-index:2147483647";
  };
  const unhide = () => { if (hidden) { hidden.style.removeProperty("display"); hidden = null; } };
  const update = () => {
    if (!target()) { if (host) host.remove(); unhide(); return; }
    if (!document.documentElement) return;
    if (!host) make();
    const anchor = storeButton();
    if (anchor) {
      if (hidden !== anchor) { unhide(); hidden = anchor; }
      if (anchor.style.getPropertyValue("display") !== "none") anchor.style.setProperty("display", "none", "important");
      if (!host.isConnected || host.previousSibling !== anchor) anchor.after(host);
      setMode("inline");
    } else {
      unhide();
      if (host.parentNode !== document.documentElement) document.documentElement.appendChild(host);
      setMode("float");
    }
  };
  let queued = false;
  const soon = () => { if (!queued) { queued = true; requestAnimationFrame(() => { queued = false; update(); }); } };
  update();
  document.addEventListener("DOMContentLoaded", update);
  new MutationObserver(soon).observe(document, { childList: true, subtree: true });
  setInterval(update, 1000);
})();
