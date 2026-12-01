#!/usr/bin/env python3
"""findfile.py - find a file from a slight memory of its name (or of words inside it).

Spotlight first (names that contain a remembered word, and files whose text contains it), then a quick walk of the usual folders for
names Spotlight missed (new or unindexed files, misspellings). Every candidate is scored by how well its name matches what was
remembered (whole words, word starts, parts of words, letters close enough), the kind of file asked for ("pdf", "photo", "video",
"presentation"...) and how recent it is. Prints the best few; reads only names and dates, never opens a file.

    python3 findfile.py "invoice march"                 # the best 8, one per line
    python3 findfile.py "the beach photo" --json --k 5  # for vdos
    python3 findfile.py "budget" --only ~/Documents     # search one folder only
"""
import difflib
import json
import math
import os
import re
import subprocess
import sys
import time

HOME = os.path.expanduser("~")
FOLDERS = ["Desktop", "Documents", "Downloads", "Pictures", "Movies", "Music", "Library/Mobile Documents/com~apple~CloudDocs"]
SKIP_DIRS = {"Library", "node_modules", ".git", "__pycache__", ".Trash", "Applications", "venv", ".venv", "site-packages", "build",
             "DerivedData", "Caches", "Photos Library.photoslibrary", "Music Library.musiclibrary"}
FILLER = {"the", "a", "an", "my", "file", "files", "called", "named", "something", "like", "that", "this", "from", "last", "week",
          "with", "and", "of", "in", "on", "to", "send", "share", "find", "search", "for", "me", "it", "which", "is", "was", "about",
          "some", "one", "whatsapp", "please", "can", "you", "where", "look", "i", "had", "have", "got", "think", "maybe", "folder", "name"}
IMG = [".jpg", ".jpeg", ".png", ".heic", ".gif", ".webp", ".tiff"]
VID = [".mp4", ".mov", ".m4v", ".avi", ".mkv"]
KINDS = {"pdf": [".pdf"], "photo": IMG, "photos": IMG, "picture": IMG, "pic": IMG, "image": IMG, "screenshot": [".png", ".jpg", ".heic"],
         "video": VID, "movie": VID, "clip": VID, "presentation": [".key", ".pptx", ".ppt", ".pdf"], "slides": [".key", ".pptx", ".ppt", ".pdf"],
         "deck": [".key", ".pptx", ".pdf"], "spreadsheet": [".xlsx", ".xls", ".numbers", ".csv"], "sheet": [".xlsx", ".xls", ".numbers", ".csv"],
         "excel": [".xlsx", ".xls"], "csv": [".csv"], "word": [".docx", ".doc", ".pages"], "document": [".pdf", ".docx", ".doc", ".pages", ".txt", ".rtf"],
         "doc": [".pdf", ".docx", ".doc", ".pages", ".txt"], "zip": [".zip"], "audio": [".m4a", ".mp3", ".wav", ".aac"],
         "recording": [".m4a", ".mp3", ".wav", ".mov"], "song": [".mp3", ".m4a", ".wav"], "text": [".txt", ".md", ".rtf"], "code": [".py", ".js", ".java", ".swift"]}


EXTS = {"pdf", "csv", "zip", "docx", "doc", "pptx", "ppt", "xlsx", "xls", "png", "jpg", "jpeg", "mp4", "mov", "key", "heic", "txt", "mp3", "wav", "m4a",
        "gif", "md", "json", "numbers", "pages"}      # an extension tells the kind of file, not a word of its name
NUMBERS = {"one": "1", "two": "2", "three": "3", "four": "4", "five": "5", "six": "6", "seven": "7", "eight": "8", "nine": "9", "ten": "10",
           "first": "1", "second": "2", "third": "3"}


def words_of(memory):
    toks = [NUMBERS.get(t, t) for t in re.findall(r"[a-z0-9]+", memory.lower())]   # "image two" is "image 2"
    kinds = set()
    for t in toks:
        kinds.update(KINDS.get(t, []))
        if t in ("pdf", "csv", "zip", "docx", "pptx", "xlsx", "png", "jpg", "mp4", "mov", "key", "heic"):
            kinds.add("." + t)
    words = [t for t in toks if t not in FILLER and t not in EXTS and (len(t) >= 2 or t.isdigit())]   # numbers and kind words count as name words
    return words, kinds


def spotlight(words, roots):
    found, by_content = set(), set()
    for root in roots:
        for w in words:
            if len(w) < 3:
                continue
            for q, bag in ((f"kMDItemFSName == '*{w}*'cd", found), (w, by_content if len(w) >= 4 else None)):
                if bag is None:
                    continue
                try:
                    r = subprocess.run(["mdfind", "-onlyin", root, q], capture_output=True, text=True, timeout=8)
                    bag.update(l for l in r.stdout.splitlines()[:400] if l)
                except Exception:
                    pass
    return found, by_content


def walk(roots, words, limit=60000):
    """names Spotlight missed: a shallow walk of the usual folders"""
    out, seen = set(), 0
    for root in roots:
        base = root.count(os.sep)
        for d, dirs, files in os.walk(root):
            dirs[:] = [x for x in dirs if not x.startswith(".") and x not in SKIP_DIRS and not x.endswith((".app", ".photoslibrary", ".bundle"))]
            if d.count(os.sep) - base >= 5:
                dirs[:] = []
            for f in files:
                seen += 1
                if seen > limit:
                    return out
                if f.startswith("."):
                    continue
                low = f.lower()
                if any(w in low for w in words) or any(close(w, low) for w in words if len(w) >= 4):
                    out.add(os.path.join(d, f))
    return out


def close(word, name):
    return any(difflib.SequenceMatcher(None, word, t).ratio() >= 0.8 for t in re.findall(r"[a-z0-9]+", name) if abs(len(t) - len(word)) <= 3)


def score(path, words, kinds, by_content):
    name = os.path.basename(path).lower()
    stem, ext = os.path.splitext(name)
    toks = re.findall(r"[a-z0-9]+", stem)
    parts = []
    for w in words:
        best = 0.0
        if w.isdigit():                                               # a number matches only the same number: "(2)" is not "(1)"
            parts.append(1.0 if w in toks else 0.0)
            continue
        for t in toks:
            if t == w:
                best = max(best, 1.0)
            elif t.startswith(w) or w.startswith(t) and len(t) >= 3:
                best = max(best, 0.8)
            elif w in t:
                best = max(best, 0.7)
            elif abs(len(t) - len(w)) <= 3 and len(w) >= 4:
                best = max(best, 0.75 * difflib.SequenceMatcher(None, w, t).ratio() if difflib.SequenceMatcher(None, w, t).ratio() >= 0.75 else 0)
        if best == 0 and w in stem.replace(" ", "").replace("_", "").replace("-", ""):
            best = 0.6
        parts.append(best)
    s = sum(parts) / max(1, len(parts))
    if parts and all(x >= 1.0 for x in parts):
        s += 0.35                                                     # every word said is a whole word of the name: that file first
    if path in by_content and s < 0.5:
        s = max(s, 0.45)                                              # the remembered words are inside it
    if kinds:                                                         # the kind asked for; but "the image" may well be "image (2).pdf"
        named = any(w in toks and w in KINDS for w in words)
        s += 0.15 if ext in kinds else (0 if named else -0.25)
    try:
        age = (time.time() - os.path.getmtime(path)) / 86400
    except OSError:
        return -1
    return s + 0.12 * math.exp(-age / 30)


def human_age(t):
    d = (time.time() - t) / 86400
    if d < 1 / 24:
        return "just now"
    if d < 1:
        return f"{int(d * 24)} h ago"
    if d < 2:
        return "yesterday"
    if d < 60:
        return f"{int(d)} days ago"
    return time.strftime("%d %b %Y", time.localtime(t))


def human_size(n):
    for u in ("B", "KB", "MB", "GB"):
        if n < 1024 or u == "GB":
            return f"{n:.0f} {u}" if u == "B" else f"{n:.1f} {u}"
        n /= 1024


def find(memory, only=None, k=8):
    words, kinds = words_of(memory)
    if not words and not kinds:
        return []
    roots = [os.path.expanduser(only)] if only else [os.path.join(HOME, f) for f in FOLDERS if os.path.isdir(os.path.join(HOME, f))]
    found, by_content = spotlight(words, roots) if words else (set(), set())
    found |= by_content | (walk(roots, words) if words else set())
    rows = []
    for p in found:
        if not os.path.isfile(p) or "/." in p or any(f"/{x}/" in p for x in SKIP_DIRS):
            continue
        s = score(p, words, kinds, by_content)
        if s > 0.3:
            st = os.stat(p)
            rel = os.path.dirname(p).replace(HOME, "~", 1)
            rows.append({"path": p, "name": os.path.basename(p), "folder": rel, "modified": human_age(st.st_mtime), "size": human_size(st.st_size),
                         "bytes": st.st_size, "score": round(s, 3)})
    rows.sort(key=lambda r: -r["score"])
    return rows[:k]


def main():
    a = sys.argv[1:]
    if not a or a[0].startswith("--"):
        print(__doc__); sys.exit(2)
    only = a[a.index("--only") + 1] if "--only" in a else None
    k = int(a[a.index("--k") + 1]) if "--k" in a else 8
    rows = find(a[0], only, k)
    if "--json" in a:
        print(json.dumps(rows)); return
    for i, r in enumerate(rows, 1):
        print(f"{i}. {r['name']}  ({r['folder']}, {r['modified']}, {r['size']})  {r['score']}")
    if not rows:
        print("nothing close")


if __name__ == "__main__":
    main()
