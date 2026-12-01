#!/usr/bin/env python3
"""vdos's teacher: Claude through the Claude CLI (claude -p), never the API.

The brain asks the teacher only about requests it does not know yet. The teacher answers with one decision, as JSON:
  command  an existing command (and the text for a {text} slot)
  recipe   a new command: an argv list run without a shell, for the owner to approve with a click (the brain checks it again)
  answer   a short answer to a question (Claude may search the web for it)
  cant     why not
Claude runs with no tools except web search, no session saved, in an empty folder, with only the request and the command book.
If the CLI is not signed in or does not answer, an offline stand-in answers instead and says so.

  python3 teacher.py [--port 8997] [--model <alias>] [--per-day 300] [--stand-in]
"""
import argparse, json, os, re, shutil, subprocess, tempfile, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

STATE = os.path.expanduser('~/.vdos')
SCHEMA = {
    'type': 'object',
    'properties': {
        'kind': {'type': 'string', 'enum': ['command', 'recipe', 'answer', 'cant']},
        'name': {'type': 'string'},
        'slot': {'type': 'string'},
        'argv': {'type': 'array', 'items': {'type': 'string'}},
        'phrases': {'type': 'array', 'items': {'type': 'string'}},
        'text': {'type': 'string'},
    },
    'required': ['kind'],
}
SYSTEM = """You are the teacher inside vdos, a voice-driven DOS on its owner's own Mac (macOS 26, Apple Silicon). The owner speaks; \
on-device speech recognition turns it into text, so expect small recognition mistakes. vdos's own learners (Model L and its All Nets) \
did not know this request, so it came to you. Whatever you decide, they learn from it, and next time they answer without you.

Decide ONE of these and reply with only the JSON object:
- {"kind": "command", "name": "<exact name of an existing command>", "slot": "<only for a command whose argv has {text}: the words to fill in>"}
- {"kind": "recipe", "name": "<new command name, 2 to 5 lowercase words>", "argv": ["program", "arg", ...], "slot": "<the variable part of this request, if argv has {text}>", "phrases": ["3 to 5 other ways the owner might say it"]}
- {"kind": "answer", "text": "<a short spoken-style answer, at most 3 sentences>"}
- {"kind": "cant", "text": "<one sentence: why not>"}

Rules:
- When the request has a variable part (a song, an artist, a person, a place, a search term), write the recipe so it works for ANY \
value: put {text} in the argv where the value goes, give "slot" with this request's value, and write the phrases with {text} in its place \
(for example "play {text} on spotify", "put on {text}", "I want to hear {text}"). To play music on Spotify use ["vdos:spotify-play", "{text}"] (vdos finds the track and plays it). vdos also has its own actions for meetings \
and messages (each one after the owner clicks Run; vdos presses Send only if the owner turned auto-send on): ["vdos:meet-new"] creates a new Google Meet and keeps its link; \
["vdos:meet-share", "{text}"] creates one and opens WhatsApp chats with its link for the people named in {text}; ["vdos:whatsapp", "{text}"] \
opens WhatsApp chats with the last meeting link for the people named in {text}; ["vdos:whatsapp-next"] opens the next person's chat; \
["vdos:save-contact", "{text}"] saves a name and number ({text} is "name number"). ["vdos:whatsapp-message", "{text}"] sends \
any other WhatsApp message: {text} holds the message and the people, as said ("hi to manavmenon", "ravi i am running late"). Use it for \
messages that are not a meeting link; never use vdos:meet-share for them. For these, {text} holds only the names or the name and number. \
["vdos:whatsapp-call", "{text}"] starts a WhatsApp voice call (a video call if {text} says video) to the one person named in {text} ("manav menon", "video priya").
- Prefer an existing command whenever one does the job. Never pick a command listed as rejected: the owner said it was wrong.
- A recipe is an argv list run WITHOUT a shell: no pipes, no redirection, no ; or &&, no globbing, no ~ expansion. It runs in the \
owner's project folder. Programs that run at once: ls, pwd, date, cal, uptime, whoami, hostname, sw_vers, df, du, vm_stat, pmset, \
ipconfig, ping (always with -c), ps, which, wc, file, stat, mdfind, find (no -delete or -exec), say, system_profiler, sysctl, top \
(always with -l 1), uname, open (with -a App, an http(s) URL or a spotify: link), vdos:spotify-play, vdos:meet-new, git status/log/diff/show/branch/remote. Programs the owner must confirm: \
cat, head, tail, grep, python3, node, npm, npx, pytest, make, swift, brew, curl (GET only), kill, pkill, code, git add/commit/pull/fetch/push, \
vdos:meet-share, vdos:whatsapp, vdos:whatsapp-next, vdos:save-contact, vdos:whatsapp-message, vdos:whatsapp-call. \
Anything else (rm, mv, cp, sudo, shells, osascript, launchctl, defaults, ssh, force or hard flags) is refused: answer cant instead.
- Never write a recipe that deletes, moves, overwrites, sends messages or money, changes settings, or reads secrets or keys.
- Use web search only to answer a question with an answer, never to build a recipe.
- If the request is a question (what, who, how, why...) and no command answers it, answer it."""

STOP = set("the a an my me is it to of for please can you what how show i in on this that and do does what's whats tell give "
           "let let's lets are be with up at now".split())


def token():
    with open(os.path.join(STATE, 'token')) as f:
        return f.read().strip()


def words(s):
    return set(re.findall(r"[a-z0-9']+", s.lower())) - STOP


def stand_in(req, book, rejected):
    """offline answers when the CLI cannot: plain word matching, a few patterns; it says it is the stand-in"""
    r = req.lower().strip().rstrip('?.!')
    m = re.search(r"(?:search(?: the web| google| online)?|google|look up)\s+(?:for\s+)?(.+)$", r)
    if m and any(c['name'] == 'search the web' for c in book) and 'search the web' not in rejected:
        return {'kind': 'command', 'name': 'search the web', 'slot': m.group(1)}
    m = re.match(r"^(?:please\s+)?(?:play|put on)\s+(?:the\s+song\s+)?(.+?)(?:\s+(?:on|in)\s+spotify)?$", r)
    if m and 'spotify' in r:
        return {'kind': 'recipe', 'name': 'play on spotify', 'argv': ['vdos:spotify-play', '{text}'], 'slot': m.group(1),
                'phrases': ['play {text} on spotify', 'put on {text}', 'play the song {text}', 'spotify {text}']}
    m = re.match(r"^(?:please\s+)?(?:open|launch|start)\s+(?:the\s+)?([a-z0-9 .]+?)(?:\s+app)?$", r)
    if m:
        app = m.group(1).strip()
        known = [c for c in book if c['name'] not in rejected and words(c['name']) and words(c['name']) <= words('open ' + app)]
        if not known:
            return {'kind': 'recipe', 'name': 'open ' + app, 'argv': ['open', '-a', app.title()], 'phrases': ['launch ' + app, 'start ' + app]}
    ws, best, score = words(r), None, 0.0
    for c in book:
        if c['name'] in rejected:
            continue
        cw = words(' '.join([c['name']] + list(c.get('say') or [])))
        s = len(ws & cw) / max(1.0, len(ws) ** 0.5 * 1.5)
        if s > score:
            best, score = c, s
    if best is not None and score >= 0.34:
        return {'kind': 'command', 'name': best['name']}
    if r.split(' ')[0] in ('what', 'who', 'why', 'how', 'when', 'where', 'which', 'is', 'are', 'can', 'does', 'do'):
        return {'kind': 'answer', 'text': "I'm the offline stand-in, so I can't look that up. Sign in the Claude CLI and Claude will answer."}
    return {'kind': 'cant', 'text': "I'm the offline stand-in and I don't know that one yet."}


class Teacher:
    def __init__(self, a):
        self.a, self.lock = a, threading.Lock()
        self.claude = shutil.which('claude') or os.path.expanduser('~/.local/bin/claude')
        self.cwd = tempfile.mkdtemp(prefix='vdos-teacher-')               # an empty folder: nothing for it to read
        self.day, self.calls, self.last_error, self.signed_in = time.strftime('%Y-%m-%d'), 0, '', None
        self.checked = 0.0
        if not a.stand_in:
            threading.Thread(target=self.check_login, daemon=True).start()

    def check_login(self):
        """is the CLI signed in? (claude auth status, JSON); checked at start and every 30 s while the app asks for status"""
        self.checked = time.time()
        try:
            p = subprocess.run([self.claude, 'auth', 'status'], capture_output=True, text=True, timeout=20)
            self.signed_in = bool(json.loads(p.stdout or '{}').get('loggedIn'))
            if self.signed_in and 'sign' in self.last_error.lower():
                self.last_error = ''
            elif not self.signed_in:
                self.last_error = 'Claude CLI is not signed in (run: claude auth login)'
        except Exception:
            pass

    def status(self):
        if not self.a.stand_in and time.time() - self.checked > 30:
            threading.Thread(target=self.check_login, daemon=True).start()
        return {'mode': 'stand-in' if self.a.stand_in else 'claude-cli', 'signed_in': self.signed_in, 'calls_today': self.calls,
                'per_day': self.a.per_day, 'last_error': self.last_error, 'model': self.a.model or 'the CLI default'}

    def ask(self, req, book, rejected):
        t0 = time.time()
        if self.a.stand_in:
            return dict(stand_in(req, book, rejected), by='stand-in', ms=0)
        with self.lock:
            today = time.strftime('%Y-%m-%d')
            if today != self.day:
                self.day, self.calls = today, 0
            if self.calls >= self.a.per_day:
                return dict(stand_in(req, book, rejected), by='stand-in', note=f'Claude CLI daily limit ({self.a.per_day}) reached', ms=0)
            self.calls += 1
        lines = [f'The owner said: "{req}"', '', 'Command book (name, argv, risk, ways it has been said):']
        for c in book:
            lines.append(f'- {c["name"]}: {json.dumps(c.get("argv"))} ({c.get("risk")}); said as: {"; ".join((c.get("say") or [])[:3])}')
        if rejected:
            lines += ['', 'Rejected by the owner for this request: ' + ', '.join(rejected)]
        cmd = [self.claude, '-p', '\n'.join(lines), '--output-format', 'json', '--safe-mode', '--no-session-persistence',
               '--system-prompt', SYSTEM, '--json-schema', json.dumps(SCHEMA), '--tools', 'WebSearch', '--allowedTools', 'WebSearch',
               '--effort', 'low']
        if self.a.model:
            cmd += ['--model', self.a.model]
        try:
            p = subprocess.run(cmd, cwd=self.cwd, capture_output=True, text=True, timeout=120)
            out = json.loads(p.stdout or '{}')
        except Exception as e:                                           # a timeout, a missing CLI, output that is not JSON
            self.last_error = f'{type(e).__name__}: {e}'[:200]
            return dict(stand_in(req, book, rejected), by='stand-in', note='Claude CLI did not answer', ms=int(1000 * (time.time() - t0)))
        if out.get('is_error') or not out:
            msg = str(out.get('result') or p.stderr or 'no answer')[:200]
            self.last_error = msg
            if 'auth' in msg.lower() or 'login' in msg.lower() or 'oauth' in msg.lower():
                self.signed_in = False
                msg = 'Claude CLI is not signed in (run: claude auth login)'
            return dict(stand_in(req, book, rejected), by='stand-in', note=msg, ms=int(1000 * (time.time() - t0)))
        self.signed_in, self.last_error = True, ''
        dec = out.get('structured_output')
        if not isinstance(dec, dict):
            txt = str(out.get('result') or '')
            i, j = txt.find('{'), txt.rfind('}')
            try:
                dec = json.loads(txt[i:j + 1]) if i >= 0 < j else None
            except ValueError:
                dec = None
        if not isinstance(dec, dict) or dec.get('kind') not in ('command', 'recipe', 'answer', 'cant'):
            return dict(stand_in(req, book, rejected), by='stand-in', note='Claude CLI answer was not a decision', ms=int(1000 * (time.time() - t0)))
        dec = {k: v for k, v in dec.items() if k in ('kind', 'name', 'slot', 'argv', 'phrases', 'text')}
        return dict(dec, by='claude', ms=int(1000 * (time.time() - t0)), cost_usd=out.get('total_cost_usd'))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--port', type=int, default=8997)
    ap.add_argument('--model', default='')
    ap.add_argument('--per-day', type=int, default=300)
    ap.add_argument('--stand-in', action='store_true')
    a = ap.parse_args()
    t, tok = Teacher(a), token()

    class H(BaseHTTPRequestHandler):
        def log_message(self, *x):
            pass

        def reply(self, code, obj):
            b = json.dumps(obj).encode()
            self.send_response(code)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Content-Length', str(len(b)))
            self.end_headers()
            self.wfile.write(b)

        def do_GET(self):
            if self.headers.get('X-VDOS-Token') != tok:
                return self.reply(403, {'error': 'token'})
            if self.path == '/status':
                return self.reply(200, t.status())
            self.reply(404, {'error': 'no such path'})

        def do_POST(self):
            if self.headers.get('X-VDOS-Token') != tok:
                return self.reply(403, {'error': 'token'})
            if self.path != '/ask':
                return self.reply(404, {'error': 'no such path'})
            n = int(self.headers.get('Content-Length') or 0)
            try:
                q = json.loads(self.rfile.read(n) or b'{}')
                self.reply(200, t.ask(str(q.get('request', ''))[:500], list(q.get('book') or []), list(q.get('rejected') or [])))
            except Exception as e:
                self.reply(500, {'error': f'{type(e).__name__}'})

    s = ThreadingHTTPServer(('127.0.0.1', a.port), H)
    print(f'teacher on 127.0.0.1:{a.port} ({"stand-in" if a.stand_in else "Claude CLI"})', flush=True)
    s.serve_forever()


if __name__ == '__main__':
    main()
