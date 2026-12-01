// vdos bridge, inside WhatsApp Web: every few seconds, look at the chat list for unread chats from the people vdos messaged recently,
// and pass each new reply (the chat's name and its last message) to vdos. Other chats are never read or sent anywhere.
// It also does vdos's jobs here (press Send for a message vdos typed, press a chat's call button), so vdos needs no Accessibility permission.
(() => {
  if (window.__vdosBridge) return;
  window.__vdosBridge = true;
  const seen = new Set();                                        // name + text already passed on
  let watch = [], phones = [], lastWatch = 0, lastHealth = 0;
  const ask = (msg) => new Promise((ok) => { try { chrome.runtime.sendMessage(msg, (r) => ok(r || {})); } catch (e) { ok({}); } });

  function rows() {
    const sel = ['#pane-side [role="listitem"]', '#pane-side [role="row"]', '[aria-label="Chat list"] [role="listitem"]', '[aria-label="Chat list"] [role="row"]'];
    for (const s of sel) { const r = document.querySelectorAll(s); if (r.length) return [...r]; }
    return [];
  }
  function readRow(row) {
    const spans = [...row.querySelectorAll('span[title]')].map((s) => s.getAttribute('title')).filter(Boolean);
    const title = spans[0] || '';
    let text = spans.length > 1 ? spans[spans.length - 1] : '';
    if (!text) { const lines = (row.innerText || '').split('\n').map((l) => l.trim()).filter(Boolean); text = lines.length > 2 ? lines[lines.length - 2] : ''; }
    const unread = !!row.querySelector('[aria-label*="unread" i]');
    return { title, text, unread };
  }
  // the chat that is open: its name and newest incoming message (a reply in an open chat often gets no "unread" badge)
  const baseline = new Map();                                    // what was already there when vdos first saw the chat open
  let diag = {};
  function openChat() {
    const main = document.querySelector('#main');
    diag = { main: !!main };
    if (!main) return null;
    const hs = main.querySelectorAll('header span[title]'), hd = main.querySelectorAll('header [dir="auto"]');
    diag.hTitle = hs.length; diag.hDir = hd.length;
    let title = '';
    const h = hs[0] || hd[0];
    if (h) title = (h.getAttribute('title') || h.textContent || '').trim();
    const sel = document.querySelector('#pane-side [aria-selected="true"]');
    diag.selRow = !!sel;
    if (!title && sel) { const st = sel.querySelector('span[title]'); if (st) title = (st.getAttribute('title') || '').trim(); }
    let ins = main.querySelectorAll('.message-in');
    diag.msgIn = ins.length;
    const df = main.querySelectorAll('[data-id^="false_"]');
    diag.dataFalse = df.length;
    if (!ins.length) ins = df;
    const last = ins[ins.length - 1];
    diag.titleLen = title.length; diag.titleDigits = title.replace(/\D/g, '').length;
    if (!title || !last) return { title, text: '' };
    const t = last.querySelector('span.selectable-text') || last.querySelector('.copyable-text [dir]') || last.querySelector('span[dir="ltr"]') || last.querySelector('[dir="auto"]');
    const text = ((t ? t.innerText : '') || '').trim();
    diag.lastLen = text.length;
    return { title, text };
  }
  const matches = (title) => {                                  // by name, or by number when the phone shows the chat as a number
    const t = title.toLowerCase(), d = t.replace(/\D/g, '');
    if (d.length >= 10 && phones.some((p) => p.length === 10 && d.endsWith(p))) return true;
    return watch.some((n) => t === n || t.startsWith(n + ' ') || t.split(/\s+/)[0] === n.split(/\s+/)[0]);
  };

  async function tick() {
    if (Date.now() - lastWatch > 15000) { const r = await ask({ type: 'watch' }); watch = (r.names || []).map((n) => n.toLowerCase()); phones = (r.phones || []).map((p) => String(p).slice(-10)); lastWatch = Date.now(); }
    const rs = rows();
    let unread = 0, matched = 0;
    if (watch.length) for (const row of rs) {
      const { title, text, unread: u } = readRow(row);
      if (u) unread++;
      if (!u || !title || !text || !matches(title)) continue;
      matched++;
      const key = title + '\u0001' + text;
      if (seen.has(key)) continue;
      seen.add(key);
      ask({ type: 'incoming', title, text });
    }
    let open = 0;
    const oc = watch.length ? openChat() : null;
    if (oc && oc.title) diag.titleWatched = matches(oc.title);
    if (oc && oc.title && matches(oc.title)) {
      open = 1;
      if (!baseline.has(oc.title)) baseline.set(oc.title, oc.text);           // first look: remember, do not report
      else if (oc.text && oc.text !== baseline.get(oc.title)) {
        baseline.set(oc.title, oc.text);
        const key = oc.title + '\u0001' + oc.text;
        if (!seen.has(key)) { seen.add(key); ask({ type: 'incoming', title: oc.title, text: oc.text }); }
      }
    }
    if (Date.now() - lastHealth > (watch.length ? 15000 : 60000)) { lastHealth = Date.now(); ask({ type: 'health', counts: { rows: rs.length, unread, matched, watching: watch.length, openWatched: open, ...diag } }); }
  }
  setInterval(tick, 4000);
  setTimeout(tick, 3000);

  // ---- jobs from vdos (only ones it made in the last 40 s, after the owner said Run): press Send for the message vdos typed into a chat,
  // or press a chat's call button. Done here, inside the page, so vdos needs no Accessibility permission and Chrome need not be in front.
  const sleep = (ms) => new Promise((ok) => setTimeout(ok, ms));
  const norm = (t) => String(t || '').toLowerCase().replace(/[^a-z0-9ऀ-࿿]+/g, '');
  const shown = (el) => !!el && (el.offsetParent !== null || el.getClientRects().length > 0);
  const labelOf = (el) => ((el.getAttribute && (el.getAttribute('aria-label') || el.getAttribute('title') || el.getAttribute('data-icon'))) || '').trim();
  function chatTitle() {
    const main = document.querySelector('#main'); if (!main) return '';
    const h = main.querySelector('header span[title]') || main.querySelector('header [dir="auto"]');
    return h ? (h.getAttribute('title') || h.textContent || '').trim() : '';
  }
  // Is the open chat the job's person? WhatsApp shows the name saved on the phone, which may differ from vdos's name, and no number for
  // saved contacts. So, in order: the number inside the chat's message ids settles it; else the title (name or number); else the first chat
  // opened after this page loaded for the job (vdos's own link loaded it) - and for a message, the box must also hold vdos's exact words.
  const bootAt = Date.now(); let firstTitle = '';
  const firstWatch = setInterval(() => { if (!firstTitle) firstTitle = chatTitle(); if (firstTitle || Date.now() - bootAt > 60000) clearInterval(firstWatch); }, 250);
  function chatDigits() {
    for (const el of document.querySelectorAll('#main [data-id]')) { const m = /^(?:true|false)_(\d{10,15})@c\.us/.exec(el.getAttribute('data-id') || ''); if (m) return m[1]; }
    return '';
  }
  function isChatOf(j) {
    const t = chatTitle(); if (!t) return false;
    const p = String(j.phone || '').slice(-10), cd = chatDigits();
    if (cd) return p.length === 10 && cd.endsWith(p);
    const d = t.replace(/\D/g, ''), n = String(j.name || '').toLowerCase(), tl = t.toLowerCase();
    if ((d.length >= 10 && p.length === 10 && d.endsWith(p)) || tl === n || (n && tl.split(/\s+/)[0] === n.split(/\s+/)[0])) return true;
    return !!firstTitle && t === firstTitle && bootAt >= (j.at || 0) - 15000;
  }
  function blocker() {                                             // why WhatsApp cannot do it: not signed in, or a bad number
    const txt = (document.body.innerText || '').slice(0, 4000).toLowerCase();
    if (document.querySelector('canvas[aria-label*="scan" i]') || /log ?in(to)? whatsapp|use whatsapp on your computer|scan the qr/.test(txt) && !document.querySelector('#pane-side')) return 'WhatsApp Web is not signed in';
    for (const d of document.querySelectorAll('[role="dialog"], [data-animate-modal-popup]')) if (/invalid/i.test(d.innerText || '')) return 'WhatsApp says this phone number is not on WhatsApp';
    return null;
  }
  function buttonLabels(root) {                                    // for fixing selectors: the buttons' names, never the chat's name or any number
    const t = chatTitle().toLowerCase(), out = [];
    if (root) for (const el of root.querySelectorAll('button, [role="button"], [data-icon]')) {
      const l = labelOf(el); if (!l || l.length > 30 || /\d{5,}/.test(l) || (t && l.toLowerCase().includes(t))) continue;
      if (!out.includes(l)) out.push(l); if (out.length >= 12) break;
    }
    return out;
  }
  function composeBox() {
    const f = document.querySelector('#main footer'); if (!f) return null;
    return f.querySelector('[contenteditable="true"][role="textbox"]') || f.querySelector('[contenteditable="true"]');
  }
  function sendButton() {
    const f = document.querySelector('#main footer'); if (!f) return null;
    for (const el of f.querySelectorAll('button, [role="button"], [aria-label], [data-icon]')) {
      const l = labelOf(el);
      if (/voice|audio|record|ptt|mic|sticker|emoji|attach|plus|clip/i.test(l)) continue;
      if (/^send$/i.test(l) || /(^|[-\s])send($|[-\s])/i.test(l)) { const b = el.closest('button, [role="button"]') || el; if (shown(b)) return b; }
    }
    return null;
  }
  function lastOutgoing() { const o = document.querySelectorAll('#main .message-out'); return o.length ? (o[o.length - 1].innerText || '') : ''; }
  async function doSend(j) {
    const until = Date.now() + 20000, want = norm(j.text).slice(0, 24);
    let box = null;
    while (Date.now() < until) {
      const why = blocker(); if (why) return { ok: false, reason: why };
      box = composeBox();
      if (isChatOf(j) && box && (want ? norm(box.innerText).includes(want) : (box.innerText || '').trim().length > 0)) break;   // emoji-only: any text
      box = null; await sleep(500);
    }
    if (!box) return { ok: false, reason: isChatOf(j) ? 'the message was not typed in the chat' : 'the chat did not open', labels: buttonLabels(document.querySelector('#main footer')) };
    await sleep(400);
    for (let attempt = 0; attempt < 2; attempt++) {
      const b = sendButton();
      if (!b) return { ok: false, reason: 'no Send button in the chat', labels: buttonLabels(document.querySelector('#main footer')) };
      const before = norm(lastOutgoing());
      b.click();
      for (let i = 0; i < 16; i++) {
        await sleep(250);
        const left = composeBox(), out = norm(lastOutgoing());
        if ((left && (left.innerText || '').trim() === '') || (out !== before && want && out.includes(want.slice(0, 12)))) return { ok: true, how: 'pressed Send' };
      }
    }
    return { ok: false, reason: 'Send was pressed but the message stayed in the box' };
  }
  function findCall(root, video) {
    const want = video ? /video[\s-]*call/i : /(voice|audio)[\s-]*call|^call$/i, icon = video ? /video/i : /voice|audio|phone|^call/i, not = video ? /voice|audio/i : /video/i;
    if (root) for (const el of root.querySelectorAll('button, [role="button"], [role="menuitem"], [aria-label], [title], [data-icon]')) {
      const l = labelOf(el); if (!l || not.test(l)) continue;
      if (want.test(l) || (el.getAttribute('data-icon') && icon.test(el.getAttribute('data-icon')))) { const b = el.closest('button, [role="button"], [role="menuitem"]') || el; if (shown(b)) return b; }
    }
    return null;
  }
  function popupChoice(video) {                                    // a menu (Voice call / Video call) or a "Call?" question after the press
    const want = video ? /^(video call|start video call)$/i : /^(voice call|audio call|call|start call|start voice call)$/i;
    for (const el of document.querySelectorAll('[role="menu"] *, [role="dialog"] *, [role="application"] li, [data-animate-dropdown-item], [data-animate-modal-popup] *')) {
      const l = (el.getAttribute('aria-label') || el.innerText || '').trim();
      if (l && l.length < 30 && want.test(l)) { const b = el.closest('button, [role="button"], [role="menuitem"], li') || el; if (shown(b)) return b; }
    }
    return null;
  }
  const inCall = () => !!document.querySelector('[aria-label*="end call" i], [title*="end call" i], [aria-label*="hang up" i], [data-icon*="end-call" i]');
  async function doCall(j) {
    const until = Date.now() + 20000;
    while (Date.now() < until && !isChatOf(j)) { const why = blocker(); if (why) return { ok: false, reason: why }; await sleep(500); }
    if (!isChatOf(j)) return { ok: false, reason: 'the chat did not open' };
    await sleep(700);
    const head = document.querySelector('#main header');
    let b = findCall(head, !!j.video), how = 'pressed the call button';
    if (!b) {                                                      // one "Call" button with a menu behind it
      const menu = head && [...head.querySelectorAll('button, [role="button"]')].find((el) => /^calls?$|^call options$|^start a call$/i.test(labelOf(el)) && shown(el));
      if (menu) { menu.click(); await sleep(700); b = popupChoice(!!j.video); how = 'pressed Call, then ' + (j.video ? 'Video call' : 'Voice call'); }
    }
    if (!b) return { ok: false, reason: 'no call button in the chat (WhatsApp may not offer calls in the browser on this account yet)', labels: buttonLabels(head) };
    b.click();
    await sleep(900);
    const more = popupChoice(!!j.video);
    if (more) { more.click(); how += ', then confirmed'; await sleep(600); }
    for (let i = 0; i < 8 && !inCall(); i++) await sleep(250);
    return { ok: true, how: how + (inCall() ? ' (the call screen is up)' : '') };
  }
  // a file: get it from vdos, put it into WhatsApp's Document input (a photo or video into Photos & videos), check that WhatsApp opened
  // its preview with this file, then press that preview's Send. WhatsApp refuses a document put into its photo, audio or sticker input
  // ("1 file you tried adding is not supported", the owner saw it on 1 Dec 2026), so an input is chosen by what it accepts, never because
  // it comes first. If WhatsApp still refuses or shows no preview, the file is dropped onto the chat, as dragging it in from Finder does.
  // Only a Send button that appeared with the preview is pressed.
  function attachButton() {
    const f = document.querySelector('#main footer'); if (!f) return null;
    for (const el of f.querySelectorAll('button, [role="button"], [aria-label], [data-icon]')) {
      const l = labelOf(el);
      if (/attach|plus|clip/i.test(l) && !/sticker|emoji/i.test(l)) { const b = el.closest('button, [role="button"]') || el; if (shown(b)) return b; }
    }
    return null;
  }
  const accepts = (i) => (i.getAttribute('accept') || '').trim();
  const fileInputs = () => [...document.querySelectorAll('input[type="file"]')];
  function docInput() {                                            // Document takes any file: accept="*" (or nothing, or */*)
    const ins = fileInputs();
    return ins.find((i) => accepts(i) === '*' || accepts(i) === '*/*') || ins.find((i) => !accepts(i)) || ins.find((i) => /application\/|\.pdf\b/.test(accepts(i))) || null;
  }
  const mediaInput = () => fileInputs().find((i) => /image\//.test(accepts(i)) && /video\//.test(accepts(i))) || null;
  function menuItem(re) {                                          // an item of the attach menu, by its words
    for (const el of document.querySelectorAll('[role="application"] li, [role="menu"] li, [role="menu"] [role="menuitem"], li[role="button"], [data-animate-dropdown-item]')) {
      const l = (el.getAttribute('aria-label') || el.innerText || '').trim();
      if (l && l.length < 40 && re.test(l) && shown(el)) return el;
    }
    return null;
  }
  const refusals = () => ((document.body.innerText || '').match(/not supported/gi) || []).length;
  const sendLike = () => [...document.querySelectorAll('[aria-label], [data-icon]')]
    .filter((el) => /^send$|(^|[-\s])send($|[-\s])/i.test(labelOf(el)) && !el.closest('#main footer')).map((el) => el.closest('button, [role="button"]') || el);
  const escape = () => (document.activeElement || document.body).dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true }));
  async function waitPreview(name, before) {                       // {send} when the preview with this file is up, {refused} if WhatsApp said no
    for (let i = 0; i < 30; i++) {
      await sleep(300);
      if (refusals() > before.refused) return { refused: true };
      const fresh = sendLike().filter((b) => !before.send.has(b) && shown(b));
      if (!fresh.length) continue;
      const caption = [...document.querySelectorAll('[contenteditable="true"]')].find((el) => !before.edit.has(el) && !el.closest('#main footer') && shown(el));
      const named = (document.body.innerText || '').split(name).length - 1 > before.named;
      if (!caption && !named) continue;
      let pick = fresh[0];                                         // the Send nearest the preview's caption box
      for (let a = caption && caption.parentElement, k = 0; a && k < 12; a = a.parentElement, k++) { const near = fresh.find((b) => a.contains(b)); if (near) { pick = near; break; } }
      return { send: pick };
    }
    return {};
  }
  function dropOnChat(file) {                                      // what dragging the file in from Finder does
    const main = document.querySelector('#main'); if (!main) return false;
    const r = main.getBoundingClientRect(), x = r.left + r.width / 2, y = r.top + r.height / 2;
    const dt = new DataTransfer(); dt.items.add(file);
    const at = () => document.elementFromPoint(x, y) || main;
    const fire = (el, type) => el.dispatchEvent(new DragEvent(type, { bubbles: true, cancelable: true, composed: true, dataTransfer: dt, clientX: x, clientY: y }));
    const t = at(); fire(t, 'dragenter'); fire(t, 'dragover');
    return new Promise((ok) => setTimeout(() => { const d = at(); fire(d, 'dragenter'); fire(d, 'dragover'); fire(d, 'drop'); ok(true); }, 400));
  }
  async function doFile(j) {
    const until = Date.now() + 20000;
    while (Date.now() < until && !isChatOf(j)) { const why = blocker(); if (why) return { ok: false, reason: why }; await sleep(500); }
    if (!isChatOf(j)) return { ok: false, reason: 'the chat did not open' };
    const got = await ask({ type: 'file', token: j.file });
    if (!got || !got.data) return { ok: false, reason: 'the file did not come from vdos' };
    const bin = atob(got.data), bytes = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    const file = new File([bytes], got.name, { type: got.mime || 'application/octet-stream' });
    const media = /^(image|video)\//.test(file.type) && !/heic|heif|tiff/i.test(file.type);
    const outBefore = document.querySelectorAll('#main .message-out').length;
    const snap = () => ({ refused: refusals(), send: new Set(sendLike()), edit: new Set(document.querySelectorAll('[contenteditable="true"]')), named: (document.body.innerText || '').split(got.name).length - 1 });
    const seen = [];                                               // for fixing selectors: what the inputs accept and the menu's words, nothing else
    let shown_ = {}, how = '', refused = false;
    const ways = media ? ['photos', 'document', 'drop'] : ['document', 'drop'];
    for (const way of ways) {
      const before = snap();
      if (way === 'drop') { escape(); await sleep(300); if (!(await dropOnChat(file))) continue; how = 'dropped it on the chat'; }
      else {
        const pickInput = way === 'photos' ? mediaInput : docInput;
        let input = pickInput();
        if (!input) { const a = attachButton(); if (a) { a.click(); for (let i = 0; i < 6 && !(input = pickInput()); i++) await sleep(250); } }
        if (!input) {                                              // the input may appear only once its menu item is chosen
          const item = menuItem(way === 'photos' ? /^photos?\s*(&|and)\s*videos?$/i : /^documents?$/i);
          if (item) { item.click(); for (let i = 0; i < 6 && !(input = pickInput()); i++) await sleep(250); }
        }
        seen.push(way + ': ' + JSON.stringify(fileInputs().map(accepts)));
        if (!input) continue;
        const dt = new DataTransfer(); dt.items.add(file);
        input.files = dt.files;
        input.dispatchEvent(new Event('input', { bubbles: true })); input.dispatchEvent(new Event('change', { bubbles: true }));
        how = way === 'photos' ? 'attached it as a photo or video' : 'attached it as a document';
      }
      shown_ = await waitPreview(got.name, before);
      if (shown_.send) break;
      refused = refused || !!shown_.refused;
      escape(); await sleep(400);
    }
    if (!shown_.send) {
      const menu = document.querySelector('[role="application"], [role="menu"]');
      return { ok: false, reason: refused ? 'WhatsApp said the file is not supported (tried as a document and by dropping it on the chat)' : 'WhatsApp did not open its preview for the file',
               labels: buttonLabels(menu || document.querySelector('#main footer')).concat(seen) };
    }
    if (!j.press) return { ok: true, how: how + ', left in the preview for you to press Send' };
    shown_.send.click();
    for (let i = 0; i < 24; i++) {
      await sleep(300);
      if (!document.contains(shown_.send) || !shown(shown_.send))
        return { ok: true, how: how + ' and pressed Send' + (document.querySelectorAll('#main .message-out').length > outBefore ? '' : ' (WhatsApp is still sending it)') };
    }
    return { ok: false, reason: 'Send was pressed but the preview stayed open' };
  }
  let jobBusy = false; const jobsDone = new Set();
  async function jobTick() {
    if (jobBusy) return;
    const r = await ask({ type: 'job' }); const j = r && r.job;
    if (!j || !j.id || jobsDone.has(j.id)) return;
    j.at = Date.now() - (Number(j.age) || 0);                    // when vdos made it (same clock: this Mac)
    jobBusy = true;
    try {
      const res = j.kind === 'send' ? await doSend(j) : j.kind === 'call' ? await doCall(j) : j.kind === 'file' ? await doFile(j) : { ok: false, reason: 'unknown job' };
      jobsDone.add(j.id); ask({ type: 'jobDone', result: Object.assign({ id: j.id }, res) });
    } catch (e) { jobsDone.add(j.id); ask({ type: 'jobDone', result: { id: j.id, ok: false, reason: 'the bridge failed: ' + String(e && e.message || e).slice(0, 80) } }); }
    finally { jobBusy = false; }
  }
  setInterval(jobTick, 1500);
})();
