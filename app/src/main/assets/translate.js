// Runs as the body of an async function in a script world of Lyra's own, which the page cannot reach: WORK is what to
// do, and ID tells one translation of the page from another. The world, with what it
// holds, lasts only while a call runs in it, so the one that starts a translation runs until its end.
const SKIP = 'script,style,noscript,code,pre,textarea,input,select,svg,math,kbd,samp,var,template,iframe,[translate=no],.notranslate,' +
  '[contenteditable]:not([contenteditable=false])';
const text = (root) => document.createTreeWalker(root, NodeFilter.SHOW_TEXT);

if (WORK === 'probe') {
  // The language that the page names, how many of its first letters are of each script, and the translation that it has.
  const own = new RegExp(ARG.split(' ').map((script) => `\\p{Script=${script}}`).join('|'), 'gu');
  let all = 0, mine = 0, node;
  if (document.body) for (const walker = text(document.body); all < 3000 && (node = walker.nextNode());) {
    const value = node.nodeValue;
    if (value.trim().length < 2 || node.parentElement?.closest(SKIP)) continue;
    all += (value.match(/\p{L}/gu) || []).length;
    mine += (value.match(own) || []).length;
  }
  return { lang: document.documentElement.lang || '', all, mine, id: globalThis.lyraWork?.id ?? 0 };
}

if (WORK === 'start') {
  globalThis.lyraWork?.end();
  const work = globalThis.lyraWork = {
    id: ID,
    /** Each has its text node, what the page wrote there, and what the translation did. */
    parts: [],
    known: new WeakMap(),
    title: null,
    changed: true,
    ended: false,
    wake: null,
    release: null,
    collect(most) {
      const found = [];
      let length = 0, node;
      if (document.title && (!this.title || (document.title !== this.title.was && document.title !== this.title.now))) {
        this.title = { was: document.title, now: null };
        found.push([-1, document.title]);
      }
      this.changed = false;
      if (document.body) for (const walker = text(document.body); (node = walker.nextNode());) {
        const value = node.nodeValue, part = this.known.get(node);
        if (part && (value === part.was || value === part.now)) continue;
        const words = value.trim();
        if (!words || !/\p{L}/u.test(words) || node.parentElement?.closest(SKIP)) continue;
        // More than fits comes with the next call.
        if (length > most) { this.changed = true; break; }
        length += words.length;
        const fresh = { node, was: value, now: null, at: part ? part.at : this.parts.length };
        this.parts[fresh.at] = fresh;
        this.known.set(node, fresh);
        found.push([fresh.at, words]);
      }
      return found;
    },
    /** Waits until the page has something new to translate. An empty list says that the translation has ended. */
    async next(most) {
      for (;;) {
        if (this.ended) return [];
        if (this.changed) {
          const found = this.collect(most);
          if (found.length) return found;
        }
        if (!this.changed) await new Promise((done) => { this.wake = done; });
        // What a page adds comes in many pieces.
        await new Promise((done) => setTimeout(done, 400));
      }
    },
    put(list) {
      this.saw(this.observer.takeRecords());
      for (const [at, words] of list) {
        if (at < 0) {
          if (this.title && document.title === this.title.was) document.title = this.title.now = words;
          continue;
        }
        const part = this.parts[at];
        // The page may have written something else there since.
        if (!part || part.node.nodeValue !== part.was) continue;
        part.now = part.was.match(/^\s*/)[0] + words + part.was.match(/\s*$/)[0];
        part.node.nodeValue = part.now;
      }
      this.observer.takeRecords();
    },
    saw(records) {
      if (!records.length) return;
      this.changed = true;
      this.wake?.();
    },
    end() {
      this.ended = true;
      this.wake?.();
      this.observer.disconnect();
      for (const part of this.parts) if (part.now !== null && part.node.nodeValue === part.now) part.node.nodeValue = part.was;
      if (this.title && this.title.now !== null && document.title === this.title.now) document.title = this.title.was;
      delete globalThis.lyraWork;
      this.release();
    },
  };
  work.observer = new MutationObserver((records) => work.saw(records));
  work.observer.observe(document, { childList: true, characterData: true, subtree: true });
  // A page that is kept for going back is as the site made it, and is translated anew if the user still wants it.
  const leave = () => work.end();
  addEventListener('pagehide', leave);
  await new Promise((done) => { work.release = done; });
  removeEventListener('pagehide', leave);
  return true;
}

const work = globalThis.lyraWork;
if (work?.id !== ID) return null;
if (WORK === 'next') return await work.next(ARG);
if (WORK === 'put') work.put(JSON.parse(ARG));
if (WORK === 'end') work.end();
return true;
