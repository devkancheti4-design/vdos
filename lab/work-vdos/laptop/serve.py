#!/usr/bin/env python3
"""serve.py - the live 3-D map of this Mac, on http://127.0.0.1:8987 (this Mac only).

  /              the map page (map3d.html)
  /map.json      every function of mac.py with its 3-D place (code shape and meaning)
  /api/search    ?q=play the next song&mode=both|words|meaning&k=8  -> the nearest functions
  /api/code      ?name=spotify_next_track  -> the function's exact lines in mac.py
and the desk where the vdos bridge (inside WhatsApp Web) picks up its jobs: mac.py's WhatsApp actions hand a job in (/job, with vdos's
token) and wait; the bridge takes it (/wa-job), may fetch a file (/wa-file) and reports back (/wa-job-done). The bridge is known by
its extension id (~/.vdos/bridge.json); nothing else can take jobs or files, and nothing is logged.

    /opt/homebrew/bin/python3 serve.py [--port 8987]
"""
import base64
import json
import mimetypes
import os
import secrets
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

import mapsearch

HERE = Path(__file__).resolve().parent
STATE = Path.home() / ".vdos"
DESK = {"job": None, "result": None, "files": {}}                    # one job at a time; files: token -> (path, good until)
COND = threading.Condition()


def _token_ok(h):
    try:
        return h.headers.get("X-VDOS-Token") == (STATE / "token").read_text().strip()
    except OSError:
        return False


def _bridge_ok(h):
    try:
        return h.headers.get("Origin") == "chrome-extension://" + json.loads((STATE / "bridge.json").read_text())["id"]
    except Exception:
        return False


def desk_job(job, claim_s, done_s):
    """hand one job to the bridge and wait for its report"""
    jid = secrets.token_hex(8)
    with COND:
        DESK["job"] = {**job, "id": jid, "at": time.time(), "claimed": False}
        DESK["result"] = None
        t0 = time.time()
        while True:
            r = DESK["result"]
            if r is not None and r.get("id") == jid:
                DESK["job"] = None
                return {"taken": True, "result": r}
            claimed = DESK["job"] is not None and DESK["job"].get("claimed")
            if not claimed and time.time() - t0 > claim_s:
                DESK["job"] = None
                return {"taken": False}
            if time.time() - t0 > done_s:
                DESK["job"] = None
                return {"taken": True, "result": {"id": jid, "ok": False, "reason": "it did not finish in time"}}
            COND.wait(0.25)


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def send(self, code, body, ctype="application/json"):
        b = body if isinstance(body, bytes) else body.encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(b)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(b)

    def read_json(self):
        n = int(self.headers.get("Content-Length") or 0)
        return json.loads(self.rfile.read(n) or b"{}") if n else {}

    def do_POST(self):
        u = urlparse(self.path)
        try:
            if u.path in ("/job", "/file-token"):
                if not _token_ok(self):
                    return self.send(403, json.dumps({"error": "token"}))
                q = self.read_json()
                if u.path == "/job":
                    return self.send(200, json.dumps(desk_job(q.get("job", {}), float(q.get("claim", 12)), float(q.get("done", 30)))))
                path = os.path.expanduser(str(q.get("path", "")))
                if not os.path.isfile(path):
                    return self.send(404, json.dumps({"error": "no such file"}))
                tok = secrets.token_hex(16)
                with COND:
                    DESK["files"] = {k: v for k, v in DESK["files"].items() if v[1] > time.time()}
                    DESK["files"][tok] = (path, time.time() + 300)
                return self.send(200, json.dumps({"token": tok}))
            if u.path.startswith("/wa-"):
                if not _bridge_ok(self):
                    return self.send(403, json.dumps({"error": "not the vdos bridge"}))
                q = self.read_json()
                if u.path == "/wa-job":
                    with COND:
                        j = DESK["job"]
                        if not j or time.time() - j["at"] > 40:
                            return self.send(200, "{}")
                        j["claimed"] = True
                        out = {k: v for k, v in j.items() if k not in ("at", "claimed")}
                        out["age"] = int((time.time() - j["at"]) * 1000)
                    return self.send(200, json.dumps({"job": out}))
                if u.path == "/wa-job-done":
                    with COND:
                        DESK["result"] = q
                        COND.notify_all()
                    return self.send(200, '{"ok": true}')
                if u.path == "/wa-file":
                    with COND:
                        f = DESK["files"].get(str(q.get("token", "")))
                    if not f or f[1] < time.time() or os.path.getsize(f[0]) > 64 * 1024 * 1024:
                        return self.send(404, json.dumps({"error": "no such file"}))
                    data = base64.b64encode(Path(f[0]).read_bytes()).decode()
                    mime = mimetypes.guess_type(f[0])[0] or "application/octet-stream"
                    return self.send(200, json.dumps({"name": os.path.basename(f[0]), "mime": mime, "data": data}))
            return self.send(404, json.dumps({"error": "not here"}))
        except Exception as e:
            return self.send(500, json.dumps({"error": f"{type(e).__name__}: {e}"}))

    def do_GET(self):
        u = urlparse(self.path)
        q = {k: v[0] for k, v in parse_qs(u.query).items()}
        try:
            if u.path in ("/", "/index.html"):
                return self.send(200, (HERE / "map3d.html").read_bytes(), "text/html; charset=utf-8")
            if u.path == "/map.json":
                return self.send(200, (HERE / "map.json").read_bytes())
            if u.path == "/api/search":
                text = q.get("q", "").strip()[:200]
                res = mapsearch.search(text, q.get("mode", "both"), int(q.get("k", "8"))) if text else []
                return self.send(200, json.dumps({"q": text, "results": res}))
            if u.path == "/api/code":
                c = mapsearch.code(q.get("name", ""))
                return self.send(200 if c else 404, json.dumps({"name": q.get("name", ""), "code": c}))
            return self.send(404, json.dumps({"error": "not here"}))
        except Exception as e:
            return self.send(500, json.dumps({"error": f"{type(e).__name__}: {e}"}))


def main():
    port = int(sys.argv[sys.argv.index("--port") + 1]) if "--port" in sys.argv else 8987
    mapsearch.load(); mapsearch.meaning_vec("warm up")
    print(f"the 3-D map of this Mac: http://127.0.0.1:{port}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()


if __name__ == "__main__":
    main()
