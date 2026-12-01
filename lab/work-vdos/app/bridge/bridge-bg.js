// vdos bridge, background: carries messages between WhatsApp Web (the content script) and vdos's brain on this Mac (127.0.0.1:8996).
// The brain knows this extension by its fixed id, so no secret is stored here. Nothing is sent anywhere else.
const BRAIN = 'http://127.0.0.1:8996';                // replies go to vdos's brain
const DESK = 'http://127.0.0.1:8987';                 // jobs and files come from the desk (serve.py, next to mac.py)

chrome.runtime.onMessage.addListener((msg, sender, reply) => {
  (async () => {
    try {
      if (msg.type === 'watch') {                                // whose replies vdos is waiting for
        const r = await fetch(BRAIN + '/wa-watch', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' });
        reply(await r.json());
      } else if (msg.type === 'incoming') {                      // a reply from one of them
        const r = await fetch(BRAIN + '/wa-incoming', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ title: msg.title, text: msg.text }) });
        reply(await r.json());
      } else if (msg.type === 'job') {                           // something vdos wants pressed: Send for its message, or a call button
        const r = await fetch(DESK + '/wa-job', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' });
        reply(await r.json());
      } else if (msg.type === 'jobDone') {                       // what happened (ok, how or why not; button names only, never chat text)
        await fetch(DESK + '/wa-job-done', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(msg.result) });
        reply({});
      } else if (msg.type === 'file') {                          // the file vdos was asked to send (only while that job is on)
        const r = await fetch(DESK + '/wa-file', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ token: msg.token }) });
        reply(r.ok ? await r.json() : {});
      } else if (msg.type === 'health') {                        // counts only, never names or text: helps fix the page reading
        await fetch(BRAIN + '/wa-health', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(msg.counts) });
        reply({});
      } else reply({});
    } catch (e) { reply({ error: 'vdos is not running' }); }
  })();
  return true;
});
