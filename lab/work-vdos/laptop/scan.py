#!/usr/bin/env python3
"""scan.py - turn this Mac into one Python codebase, mac.py.

Every app, every command an app publishes for scripting (its .sdef dictionary), every Shortcut, every command-line tool, every
System Settings page and every main folder becomes one Python function with a plain-English docstring and a risk:
  safe     vdos may run it on a spoken yes
  confirm  it changes something: needs a click
  never    on the map only: never run by voice (deleting, shutting down, raw shells, unknown tools)
It only reads app bundles, scripting dictionaries, Settings extensions and man pages. It opens, launches and runs nothing (except
`shortcuts list`, which only lists names), and it never reads what is inside your files.

    python3 scan.py        # writes mac.py and inventory.json next to this file
"""
import ast
import gzip
import json
import keyword
import plistlib
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

HERE = Path(__file__).resolve().parent
HOME = Path.home()
APP_DIRS = [Path("/Applications"), Path("/Applications/Utilities"), Path("/System/Applications"),
            Path("/System/Applications/Utilities"), HOME / "Applications"]
CORE_APPS = [Path("/System/Library/CoreServices/Finder.app"), Path("/System/Library/CoreServices/System Events.app")]
TOOL_DIRS = [Path("/usr/bin"), Path("/bin"), Path("/usr/sbin"), Path("/sbin"), Path("/opt/homebrew/bin")]
MAN_DIRS = [Path("/usr/share/man"), Path("/opt/homebrew/share/man"), Path("/Library/Developer/CommandLineTools/usr/share/man"),
            Path("/usr/local/share/man")]
SETTINGS_DIR = Path("/System/Library/ExtensionKit/Extensions")

# command-line tools vdos already runs at once (read-only), and ones that need a click; every other tool is "never" (map only)
SAFE_TOOLS = {"ls", "pwd", "date", "cal", "uptime", "whoami", "hostname", "sw_vers", "df", "du", "vm_stat", "pmset", "ipconfig",
              "ping", "ps", "which", "wc", "file", "stat", "mdfind", "say", "system_profiler", "sysctl", "top", "uname", "open"}
CONFIRM_TOOLS = {"cat", "head", "tail", "grep", "python3", "node", "npm", "npx", "pytest", "make", "swift", "brew", "curl", "kill",
                 "pkill", "code", "git", "zip", "unzip", "tar", "screencapture", "afplay", "pbcopy"}
NEVER_WORDS = ("delete", "remove", "erase", "empty", "shut down", "restart", "log out", "eject", "javascript", "do script",
               "do shell", "execute", "format", "wipe", "sleep")
CONFIRM_WORDS = ("make", "set", "duplicate", "move", "close", "save", "print", "send", "reply", "forward", "quit", "import",
                 "export", "create", "add", "rename", "compose", "post", "share", "insert", "attach", "lock", "log in", "connect",
                 "disconnect", "transfer", "accept", "decline", "redirect", "bounce", "archive", "flag", "mark", "convert")
SIMPLE = {"text": "str", "integer": "int", "real": "float", "number": "float", "boolean": "bool", "file": "str", "alias": "str"}

used = set()
functions = []        # inventory rows
out = []              # source lines of mac.py


def slug(s):
    s = re.sub(r"[^a-z0-9]+", "_", s.lower()).strip("_") or "x"
    if s[0].isdigit():
        s = "x_" + s
    return s + "_" if keyword.iskeyword(s) else s


def unique(name):
    base, n = name, 2
    while name in used:
        name = f"{base}_{n}"; n += 1
    used.add(name)
    return name


def one_line(s, limit=300):
    s = re.sub(r"\s+", " ", (s or "").replace('"""', "'").replace("\\", "")).strip()      # no backslashes: troff escapes from man pages
    return s[:limit]


def risk_of_words(name):
    n = name.lower()
    if any(w in n for w in NEVER_WORDS):
        return "never"
    if any(re.search(r"\b" + re.escape(w) + r"\b", n) for w in CONFIRM_WORDS):
        return "confirm"
    return "safe"


def emit(name, args, doc, body, **meta):
    """add one function to mac.py and to the inventory"""
    name = unique(name)
    meta_s = ", ".join(f"{k}={json.dumps(v) if isinstance(v, str) else repr(v)}" for k, v in meta.items())
    first = len(out) + 1
    out.append(f"@action({meta_s})")
    out.append(f"def {name}({args}):")
    lines = [l for l in doc.split("\n") if l.strip()]
    if len(lines) == 1:
        out.append(f'    """{lines[0]}"""')
    else:
        out.append(f'    """{lines[0]}')
        out.extend("    " + l for l in lines[1:-1])
        out.append(f'    {lines[-1]}"""')
    out.extend("    " + b for b in body.split("\n"))
    out.append("")
    out.append("")
    functions.append({"name": name, "args": args, "doc": " ".join(lines), "line": first, "lines": len(out) - first - 1, **meta})


# ------------------------------------------------------------------------------------------------------------------- apps ----

def plist(app):
    for p in (app / "Contents/Info.plist", app / "WrappedBundle/Info.plist"):
        try:
            return plistlib.loads(p.read_bytes())
        except Exception:
            pass
    for p in app.glob("Wrapper/*.app/Info.plist"):          # iPhone and iPad apps on the Mac
        try:
            return plistlib.loads(p.read_bytes())
        except Exception:
            pass
    return None


def app_name(app, p):
    n = p.get("CFBundleDisplayName") or p.get("CFBundleName") or app.stem
    n = re.sub(r"(\s*\(old\))+$", "", app.stem if len(app.stem) < len(n) + 3 else n).strip()
    return re.sub(r"(\s*\(old\))+$", "", n).strip() or app.stem


def find_apps():
    seen, apps = {}, []
    paths = []
    for d in APP_DIRS:
        if d.exists():
            paths += sorted(d.glob("*.app"))
    paths += [a for a in CORE_APPS if a.exists()]
    for a in paths:
        p = plist(a)
        if not p or not p.get("CFBundleIdentifier"):
            continue
        bid = p["CFBundleIdentifier"]
        old = "(old)" in a.stem
        if bid in seen and (old or not seen[bid]["old"]):
            continue
        rec = {"path": str(a), "bundle": bid, "name": app_name(a, p), "old": old, "plist": p}
        if bid in seen:
            apps[apps.index(seen[bid])] = rec
        else:
            apps.append(rec)
        seen[bid] = rec
    return apps


def sdef_of(app):
    p = app["plist"]
    name = p.get("OSAScriptingDefinition")
    if not name:
        return None
    for f in (Path(app["path"]) / "Contents/Resources" / name, Path(app["path"]) / "Contents/Resources" / (name + ".sdef")):
        if f.is_file():
            try:
                return ET.fromstring(re.sub(rb"<!DOCTYPE[^>]*>", b"", f.read_bytes()))
            except Exception:
                return None
    return None


def param_list(cmd):
    """[(python name, applescript name or None for the direct parameter, sdef type, optional, description)]"""
    ps = []
    d = cmd.find("direct-parameter")
    if d is not None:
        t = d.get("type") or (d.find("type").get("type") if d.find("type") is not None else "any")
        ps.append(({"text": "text", "integer": "number", "real": "number", "number": "number", "boolean": "flag",
                    "file": "path", "alias": "path"}.get(t, "target"), None, t, d.get("optional") == "yes", d.get("description", "")))
    for q in cmd.findall("parameter"):
        t = q.get("type") or (q.find("type").get("type") if q.find("type") is not None else "any")
        ps.append((slug(q.get("name", "value")), q.get("name"), t, q.get("optional") == "yes", q.get("description", "")))
    return ps


def emit_app(app, stats):
    name, bid, s = app["name"], app["bundle"], slug(app["name"])
    emit(f"{s}_open", "", f"Open {name} (the app).", f"return open_app({json.dumps(bid)})",
         risk="safe", kind="app", app=name, bundle=bid)
    emit(f"{s}_quit", "", f"Quit {name}.", f"return quit_app({json.dumps(bid)})", risk="confirm", kind="app", app=name, bundle=bid)
    root = sdef_of(app)
    if root is None:
        return
    stats["scriptable"] += 1
    for suite in root.iter("suite"):
        if suite.get("hidden") == "yes":
            continue
        for cmd in suite.findall("command"):
            if cmd.get("hidden") == "yes":
                continue
            cname = cmd.get("name", "").strip()
            if not cname:
                continue
            ps = param_list(cmd)
            simple = all(t in SIMPLE for _, _, t, _, _ in ps)
            desc = one_line(cmd.get("description")) or f"{cname[0].upper()}{cname[1:]} in {name}."
            doc = [f"{name}: {desc}"]
            for pn, an, t, opt, pd in ps:
                doc.append(f"{pn}: {one_line(pd, 160) or t}{' (optional)' if opt else ''}")
            req = [p for p in ps if not p[3]]
            opt = [p for p in ps if p[3]]
            args = ", ".join([f"{p[0]}: {SIMPLE.get(p[2], 'object')}" for p in req] + [f"{p[0]}: {SIMPLE.get(p[2], 'object')} = None" for p in opt])
            r = risk_of_words(cname)
            if simple:
                d = next((p for p in ps if p[1] is None), None)
                named = [p for p in ps if p[1] is not None]
                body = (f"return app_command({json.dumps(bid)}, {json.dumps(cname)}"
                        + (f", direct=({d[0]}, {json.dumps(d[2])})" if d else "")
                        + (", params=[" + ", ".join(f"({json.dumps(p[1])}, {p[0]}, {json.dumps(p[2])})" for p in named) + "]" if named else "")
                        + ")")
                stats["commands"] += 1
            else:
                body = 'raise NotImplementedError("this one needs an object from the app (a window, a note...): not wired yet")'
                doc.append("(Not wired yet: it needs an object from the app.)")
                stats["unwired"] += 1
            emit(f"{s}_{slug(cname)}", args, "\n".join(doc), body, risk=r, kind="app command", app=name, bundle=bid,
                 applescript=cname, wired=simple)
        for cls in suite.findall("class"):
            if cls.get("name") != "application":
                continue
            for prop in cls.findall("property"):
                if prop.get("hidden") == "yes":
                    continue
                pname, t = prop.get("name", ""), prop.get("type", "")
                if not pname:
                    continue
                pdesc = one_line(prop.get("description")) or pname
                emit(f"{s}_get_{slug(pname)}", "", f"{name}: get {pname}. {pdesc}", f"return app_get({json.dumps(bid)}, {json.dumps(pname)})",
                     risk="safe", kind="app property", app=name, bundle=bid, applescript=pname, reads=True)
                stats["properties"] += 1
                if prop.get("access", "rw") != "r" and t in SIMPLE:
                    emit(f"{s}_set_{slug(pname)}", f"value: {SIMPLE[t]}", f"{name}: set {pname}. {pdesc}",
                         f"return app_set({json.dumps(bid)}, {json.dumps(pname)}, value, {json.dumps(t)})",
                         risk="confirm", kind="app property", app=name, bundle=bid, applescript=pname)
                    stats["properties"] += 1


# ------------------------------------------------------------------------------------------------------------------ tools ----

def man_index():
    idx = {}
    for d in MAN_DIRS:
        for sec in ("man1", "man8", "man6"):
            sd = d / sec
            if sd.is_dir():
                for f in sd.iterdir():
                    n = re.sub(r"\.(1|8|6)[a-z]*(\.gz)?$", "", f.name)
                    idx.setdefault(n, f)
    return idx


def man_desc(f):
    try:
        raw = f.read_bytes()
        txt = gzip.decompress(raw).decode("utf-8", "replace") if f.suffix == ".gz" else raw.decode("utf-8", "replace")
    except Exception:
        return ""
    m = re.search(r"^\.Nd\s+(.+)$", txt, re.M)
    if m:
        return one_line(re.sub(r'\\[&(][^ ]*|\\f[A-Z]|"', "", m.group(1)), 160)
    m = re.search(r'^\.S[Hh]\s+"?NAME"?\s*\n(.+?)\n\.', txt, re.M | re.S)
    if m:
        line = re.sub(r"\\f[A-Z]|\\\(..|\\&|\\e", "", m.group(1))
        parts = re.split(r"\s\\?-+\s|\s\\\(em\s|\s–\s", line, maxsplit=1)
        return one_line(parts[1] if len(parts) > 1 else "", 160)
    return ""


def emit_tools(stats):
    idx = man_index()
    seen = set()
    for d in TOOL_DIRS:
        if not d.is_dir():
            continue
        for f in sorted(d.iterdir()):
            n = f.name
            try:
                ok = f.is_file() or f.is_symlink()
            except OSError:                                           # a link into a folder this process may not look in
                ok = f.is_symlink()
            if n in seen or n.startswith(".") or not ok:
                continue
            seen.add(n)
            desc = man_desc(idx[n]) if n in idx else ""
            stats["tools"] += 1
            if desc:
                stats["tools_described"] += 1
            r = "safe" if n in SAFE_TOOLS else "confirm" if n in CONFIRM_TOOLS else "never"
            emit(f"tool_{slug(n)}", "*args", f"{n}: {desc or 'a command-line tool in ' + str(d)}.",
                 f"return run_tool({json.dumps(str(f))}, *args)", risk=r, kind="tool", tool=n, path=str(f), **({"reads": True} if r == "safe" else {}))


# --------------------------------------------------------------------------------------------- settings, places, shortcuts ----

def clean_settings_name(n):
    n = re.sub(r"_macOS$|SettingsExtension$|SettingPane|SettingsPane|Settings Extension$| Extension$|Extension$|Settings$", "", n)
    n = re.sub(r"(?<=[a-z])(?=[A-Z])", " ", n).replace("And", "and").strip()
    return n or "Settings"


def emit_settings(stats):
    for a in sorted(SETTINGS_DIR.glob("*.appex")):
        try:
            p = plistlib.loads((a / "Contents/Info.plist").read_bytes())
        except Exception:
            continue
        if (p.get("EXAppExtensionAttributes") or {}).get("EXExtensionPointIdentifier") != "com.apple.Settings.extension.ui":
            continue
        bid = p.get("CFBundleIdentifier")
        n = clean_settings_name(p.get("CFBundleDisplayName") or p.get("CFBundleName") or a.stem)
        stats["settings"] += 1
        emit(f"settings_{slug(n)}", "", f"Open the {n} page in System Settings.",
             f"return open_url({json.dumps('x-apple.systempreferences:' + bid)})", risk="safe", kind="settings page", page=n, bundle=bid)


def emit_places(stats):
    places = [("Desktop", HOME / "Desktop"), ("Documents", HOME / "Documents"), ("Downloads", HOME / "Downloads"),
              ("Pictures", HOME / "Pictures"), ("Music", HOME / "Music"), ("Movies", HOME / "Movies"), ("home folder", HOME),
              ("iCloud Drive", HOME / "Library/Mobile Documents/com~apple~CloudDocs"), ("Applications", Path("/Applications"))]
    aiml = HOME / "aiml"
    if aiml.is_dir():
        places.append(("aiml project", aiml))
        places += [(f"{c.name} folder in aiml", c) for c in sorted(aiml.iterdir()) if c.is_dir() and not c.name.startswith(".")]
    for n, p in places:
        if p.exists():
            stats["places"] += 1
            short = "~/" + str(p.relative_to(HOME)) if str(p).startswith(str(HOME) + "/") else ("~" if p == HOME else str(p))
            emit(f"open_{slug(n)}", "", f"Open the {n} in Finder ({short}).", f"return open_path({json.dumps(short)})",
                 risk="safe", kind="place", place=n, path=short)
    emit("find_files", "query: str", "Find files on this Mac by name or content words (Spotlight), the first 20.\nquery: what to look for",
         'return run_tool("/usr/bin/mdfind", "-onlyin", str(HOME), query, limit=20)', risk="safe", kind="place")
    emit("reveal_in_finder", "path: str", "Show a file or folder in Finder.\npath: the file or folder",
         'return run_tool("/usr/bin/open", "-R", os.path.expanduser(path))', risk="safe", kind="place")


def emit_shortcuts(stats):
    try:
        names = [l.strip() for l in subprocess.run(["shortcuts", "list"], capture_output=True, text=True, timeout=20).stdout.splitlines() if l.strip()]
    except Exception:
        names = []
    for n in names:
        stats["shortcuts"] += 1
        emit(f"shortcut_{slug(n)}", "", f"Run the Shortcut “{one_line(n, 80)}”.", f"return run_tool(\"/usr/bin/shortcuts\", \"run\", {json.dumps(n)})",
             risk="confirm", kind="shortcut", shortcut=n)


# the readings' bodies: each says a short sentence, so its value can be passed on ("send my battery level to kabir")
READ = {
    'battery_status': 't = run_tool("/usr/bin/pmset", "-g", "batt")\nm = re.search(r"(\\d+)%;\\s*([^;]+);\\s*(?:(\\d+:\\d+) remaining)?", t)\nsrc = "on power" if "AC Power" in t else "on battery"\nif not m:\n    return t\nleft = f", {m.group(3)} left" if m.group(2).strip() == "discharging" and m.group(3) and m.group(3) != "0:00" else ""\nreturn f"Battery {m.group(1)}%, {m.group(2).strip()}{left}, {src}"',
    'volume_get': 't = osa("get volume settings")\nm = re.search(r"output volume:(\\d+).*output muted:(true|false)", t)\nreturn f"Volume {m.group(1)} of 100" + (", muted" if m.group(2) == "true" else "") if m else t',
    'wifi_network': 't = run_tool("/usr/sbin/ipconfig", "getsummary", "en0")\nm = re.search(r"(?m)^\\s*SSID : (.+)$", t)\nif m and "redacted" not in m.group(1):\n    return f"Wi-Fi: {m.group(1).strip()}"\nreturn "Wi-Fi is connected (macOS keeps the network\'s name from vdos)" if "BOUND" in t else "Wi-Fi is not connected"',
    'disk_space': 'u = shutil.disk_usage(HOME)\ngb = lambda n: f"{n / 1e9:.1f} GB" if n >= 1e9 else f"{n / 1e6:.0f} MB"\nreturn f"{gb(u.free)} free of {gb(u.total)} ({100 * (u.total - u.free) // u.total}% used)"',
    'memory_use': 't = run_tool("/usr/bin/vm_stat")\npage = int(re.search(r"page size of (\\d+)", t).group(1))\npages = lambda label: int(next(iter(re.findall(label + r":\\s+(\\d+)", t)), 0))\nused = (pages("Pages active") + pages("Pages wired down") + pages("Pages occupied by compressor")) * page\ntotal = int(run_tool("/usr/sbin/sysctl", "-n", "hw.memsize"))\nreturn f"Memory: {used / 2**30:.1f} GB of {total / 2**30:.0f} GB in use"',
    'cpu_load': 't = run_tool("/usr/bin/top", "-l", "1", "-n", "0")\nm = re.search(r"CPU usage: ([\\d.]+)% user, ([\\d.]+)% sys, ([\\d.]+)% idle", t)\nla = re.search(r"Load Avg: ([\\d.]+)", t)\nreturn f"Processor {100 - float(m.group(3)):.0f}% busy" + (f" (load {la.group(1)})" if la else "") if m else t',
    'uptime': 't = run_tool("/usr/bin/uptime")\nm = re.search(r"up\\s+(.*?),\\s+\\d+ users?", t)\nreturn "Up " + re.sub(r"(\\d+):(\\d+)$", lambda x: f"{int(x.group(1))} h {int(x.group(2))} min", m.group(1)) if m else t',
    'macos_version': 't = run_tool("/usr/bin/sw_vers")\nv, b = re.search(r"ProductVersion:\\s*(\\S+)", t), re.search(r"BuildVersion:\\s*(\\S+)", t)\nreturn f"macOS {v.group(1)}" + (f" (build {b.group(1)})" if b else "") if v else t',
    'time_now': 'return time.strftime("%A %-d %B %Y, %H:%M")',
    'dark_mode_get': 't = osa("tell application \\"System Events\\" to tell appearance preferences to get dark mode")\nreturn {"true": "Dark mode is on", "false": "Dark mode is off"}.get(t, t)',
}

SYSTEM = [  # name, args, doc, body, risk
    ("battery_status", "", "How much battery is left, and is it charging.", 'return run_tool("/usr/bin/pmset", "-g", "batt")', "safe"),
    ("volume_get", "", "The sound volume now (0-100), and whether it is muted.", 'return osa("get volume settings")', "safe"),
    ("volume_set", "level: int", "Set the sound volume (0-100).\nlevel: 0 is silent, 100 is loudest",
     'return osa("on run argv\\nset volume output volume (item 1 of argv as integer)\\nend run", str(level))', "safe"),
    ("mute", "", "Mute the sound.", 'return osa("set volume with output muted")', "safe"),
    ("unmute", "", "Unmute the sound.", 'return osa("set volume without output muted")', "safe"),
    ("wifi_network", "", "Which Wi-Fi network this Mac is on.", 'return run_tool("/usr/sbin/ipconfig", "getsummary", "en0")', "safe"),
    ("ip_address", "", "This Mac's IP address on the local network.", 'return run_tool("/usr/sbin/ipconfig", "getifaddr", "en0")', "safe"),
    ("disk_space", "", "How much disk space is used and free.", 'return run_tool("/bin/df", "-h", "/")', "safe"),
    ("memory_use", "", "How much memory (RAM) is in use.", 'return run_tool("/usr/bin/vm_stat")', "safe"),
    ("cpu_load", "", "How busy the processor is right now.", 'return run_tool("/usr/bin/top", "-l", "1", "-n", "0")', "safe"),
    ("uptime", "", "How long since this Mac started.", 'return run_tool("/usr/bin/uptime")', "safe"),
    ("macos_version", "", "Which version of macOS this is.", 'return run_tool("/usr/bin/sw_vers")', "safe"),
    ("time_now", "", "The date and time now.", 'return run_tool("/bin/date")', "safe"),
    ("say_aloud", "text: str", "Say something out loud.\ntext: what to say", 'return run_tool("/usr/bin/say", text)', "safe"),
    ("notify", "text: str", "Show a notification on screen.\ntext: what it says",
     'return osa("on run argv\\ndisplay notification (item 1 of argv) with title \\"vdos\\"\\nend run", text)', "safe"),
    ("open_website", "url: str", "Open a website in the browser.\nurl: the address", "return open_url(url)", "safe"),
    ("search_the_web", "query: str", "Search the web (Google) for something.\nquery: what to search for",
     'return open_url("https://www.google.com/search?q=" + urllib.parse.quote(query))', "safe"),
    ("dark_mode_get", "", "Is dark mode on.", 'return osa("tell application \\"System Events\\" to tell appearance preferences to get dark mode")', "safe"),
    ("dark_mode_set", "on: bool", "Turn dark mode on or off.\non: true for dark, false for light",
     'return osa("on run argv\\ntell application \\"System Events\\" to tell appearance preferences to set dark mode to ((item 1 of argv) is \\"True\\")\\nend run", str(on))', "confirm"),
    ("lock_screen", "", "Lock the screen (sleep the display).", 'return run_tool("/usr/bin/pmset", "displaysleepnow")', "confirm"),
    ("screenshot", "path: str = \"\"", "Take a screenshot of the whole screen.\npath: where to save it",
     'p = os.path.expanduser(path) if path else os.path.join(HOME, "Desktop", time.strftime("vdos screenshot %Y-%m-%d at %H.%M.%S.png"))\nif os.environ.get("VDOS_DRY"):\n    return f"(dry run) would save a screenshot to {p}"\nrun_tool("/usr/sbin/screencapture", "-x", p)\nif not os.path.isfile(p):\n    raise RuntimeError("The screenshot was not saved: vdos needs Screen Recording (System Settings > Privacy & Security).")\nreturn p', "confirm"),
    ("find_file", "memory: str", "Find a file from what you remember of its name or of words inside it: the best few, the newest first when they are close.\nmemory: what you remember, like the zebra report or the beach photo from goa",
     "return find_file_impl(memory)", "safe"),
    ("finder_selected_files", "", "The files selected in Finder right now (to send this or these).", "return finder_selection_impl()", "safe"),
    ("empty_trash", "", "Empty the Trash (deletes for good).", 'raise PermissionError("never by voice")', "never"),
    ("restart_mac", "", "Restart this Mac.", 'raise PermissionError("never by voice")', "never"),
    ("shut_down_mac", "", "Shut down this Mac.", 'raise PermissionError("never by voice")', "never"),
]


HEADER = '''"""mac.py - this Mac as one Python codebase.

Generated by scan.py on {when}: {total} functions. Do not edit by hand: run scan.py again.
Each function is one thing this Mac can do, with a plain-English docstring and a risk:
  safe     vdos may run it on a spoken yes
  message  it sends something to a person (a message, a file): a spoken yes, as for messages and calls
  confirm  it changes something: needs a click
  never    on the map only: never run by voice
Nothing runs when this file is imported; a function runs only when it is called (by vdos, after the owner's yes).
"""
import os
import re
import shutil
import subprocess
import time
import urllib.parse

HOME = os.path.expanduser("~")
ACTIONS = {{}}


def action(**meta):
    def wrap(fn):
        fn.meta = meta
        ACTIONS[fn.__name__] = fn
        return fn
    return wrap


def osa(script, *argv):
    r = subprocess.run(["osascript", "-e", script, *argv], capture_output=True, text=True, timeout=30)
    return (r.stdout or r.stderr).strip()


def _arg(i, kind):
    a = f"(item {{i}} of argv)"
    if kind == "boolean":
        return f"({{a}} is \\"True\\")"
    if kind in ("file", "alias"):
        return f"(POSIX file {{a}})"
    if kind in ("integer", "real", "number"):
        return f"({{a}} as {{kind}})"
    return a


def app_command(bundle, command, direct=None, params=()):
    argv, parts = [], [command]
    if direct is not None and direct[0] is not None:
        argv.append(str(direct[0])); parts.append(_arg(len(argv), direct[1]))
    for name, value, kind in params:
        if value is not None:
            argv.append(str(value)); parts.append(f"{{name}} {{_arg(len(argv), kind)}}")
    return osa(f"on run argv\\ntell application id \\"{{bundle}}\\" to {{' '.join(parts)}}\\nend run", *argv)


def app_get(bundle, prop):
    """read a setting of an app without launching it (a closed app answers: not running)"""
    return osa(f"if application id \\"{{bundle}}\\" is running then\\ntell application id \\"{{bundle}}\\" to get {{prop}}\\nelse\\nreturn \\"not running\\"\\nend if")


def app_set(bundle, prop, value, kind):
    return osa(f"on run argv\\ntell application id \\"{{bundle}}\\" to set {{prop}} to {{_arg(1, kind)}}\\nend run", str(value))


def open_app(bundle):
    return run_tool("/usr/bin/open", "-b", bundle)


def quit_app(bundle):
    return osa(f"tell application id \\"{{bundle}}\\" to quit")


def open_url(url):
    return run_tool("/usr/bin/open", url)


def open_path(path):
    return run_tool("/usr/bin/open", os.path.expanduser(path))


def find_file_impl(memory):
    """the best few files for what is remembered (findfile.py next to this file), one per line: the full path first"""
    import json as _json
    only = os.environ.get("VDOS_FILES_ONLY")
    here = os.path.dirname(os.path.abspath(__file__))
    r = subprocess.run(["/usr/bin/python3", "-I", os.path.join(here, "findfile.py"), memory, "--json", "--k", "8"] + (["--only", only] if only else []),
                       capture_output=True, text=True, timeout=60)
    rows = _json.loads(r.stdout or "[]")
    if os.environ.get("VDOS_FIND_JSON") == "1":                       # for vdos: the candidates as data, so Model L can rank them
        return _json.dumps(rows)
    rows = rows[:5]
    if not rows:
        return "Nothing close to " + repr(memory) + "."
    return "\\n".join(f"{{i}}. {{x['path']}} ({{x['modified']}}, {{x['size']}})" for i, x in enumerate(rows, 1))


def finder_selection_impl():
    """the files selected in Finder now, full paths (as data when vdos asks)"""
    import json as _json
    script = 'tell application "Finder"\\nset out to ""\\nrepeat with x in (get selection)\\nset out to out & POSIX path of (x as alias) & linefeed\\nend repeat\\nreturn out\\nend tell'
    fake = os.environ.get("VDOS_FAKE_SELECTION")                     # tests: a stand-in selection, never the owner's Finder
    paths = [p for p in (fake.split("|") if fake else osa(script).splitlines()) if p.startswith("/") and os.path.isfile(p)]
    rows = []
    for p in paths:
        n = os.path.getsize(p)
        size = str(n) + " B" if n < 1024 else (str(round(n / 1024, 1)) + " KB" if n < 1048576 else str(round(n / 1048576, 1)) + " MB")
        rows.append(dict(path=p, name=os.path.basename(p), folder=os.path.dirname(p).replace(HOME, "~", 1), modified="selected in Finder", size=size, bytes=n, score=2.0))
    if os.environ.get("VDOS_FIND_JSON") == "1":
        return _json.dumps(rows)
    if not rows:
        return "Nothing is selected in Finder."
    return "\\n".join(str(i) + ". " + r["path"] + " (selected in Finder, " + r["size"] + ")" for i, r in enumerate(rows, 1))


def run_tool(path, *args, limit=200):
    r = subprocess.run([path, *map(str, args)], capture_output=True, text=True, timeout=60)
    return "\\n".join((r.stdout or r.stderr).splitlines()[:limit])


'''


def main():
    t0 = time.time()
    stats = Counter()
    apps = find_apps()
    stats["apps"] = len(apps)
    for a in sorted(apps, key=lambda a: a["name"].lower()):
        emit_app(a, stats)
    reads = {"battery_status", "volume_get", "wifi_network", "ip_address", "disk_space", "memory_use", "cpu_load", "uptime", "macos_version",
             "time_now", "dark_mode_get", "find_file", "finder_selected_files"}
    gives = {"screenshot": {"gives": "file", "dry_ok": True}, "find_file": {"gives": "file"}, "finder_selected_files": {"gives": "file"}}
    for n, args, doc, body, r in SYSTEM:
        emit(n, args, doc, READ.get(n, body), risk=r, kind="system", **({"reads": True} if n in reads else {}), **gives.get(n, {}))
    stats["system"] = len(SYSTEM)
    emit_settings(stats)
    emit_places(stats)
    emit_shortcuts(stats)
    emit_tools(stats)
    head = HEADER.format(when=time.strftime("%Y-%m-%d %H:%M"), total=len(functions)).split("\n")
    shift = len(head) - 1
    text = "\n".join(head[:-1] + out) + "\n" + (HERE / "actions.py").read_text()      # the hand-written actions join the one codebase
    (HERE / "mac.py").write_text(text)
    for f in functions:
        f["line"] += shift
    known = {f["name"] for f in functions}
    for node in ast.parse(text).body:                                 # inventory rows for the hand-written actions, from their @action
        if isinstance(node, ast.FunctionDef) and node.decorator_list and node.name not in known:
            d = node.decorator_list[0]
            if isinstance(d, ast.Call) and getattr(d.func, "id", "") == "action":
                meta = {k.arg: ast.literal_eval(k.value) for k in d.keywords}
                doc = " ".join(l.strip() for l in (ast.get_docstring(node) or "").split("\n") if l.strip())
                functions.append({"name": node.name, "args": ast.unparse(node.args), "doc": doc, "line": d.lineno,
                                  "lines": node.end_lineno - d.lineno + 1, "handwritten": True, **meta})
    risk = Counter(f["risk"] for f in functions)
    kinds = Counter(f["kind"] for f in functions)
    (HERE / "inventory.json").write_text(json.dumps({"made": time.strftime("%Y-%m-%d %H:%M"), "stats": stats, "risk": risk,
                                                     "kinds": kinds, "functions": functions}, indent=1))
    print(f"mac.py: {len(functions)} functions, {len(head) - 1 + len(out)} lines, in {time.time() - t0:.1f} s")
    print("found:", dict(stats))
    print("kinds:", dict(kinds))
    print("risk:", dict(risk))


if __name__ == "__main__":
    main()
