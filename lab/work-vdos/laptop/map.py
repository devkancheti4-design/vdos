#!/usr/bin/env python3
"""map.py - map mac.py (this Mac as one Python codebase) with Live Vector Space, the owner's repo.

Every function in mac.py becomes a 1024-number vector made the Live Vector Space way: `live_vector_space.features` over the function's
own tokens (names and their sub-words, docstring words, keywords, the statement shape), hashed TF-IDF, unit rows. PCA squeezes them
to 3-D: that is the 3-D map of the Mac. A request becomes the same kind of vector, and its nearest functions are the cheap map; the
exact lookup is the function's own lines in mac.py. Beside it, each function's name and docstring also get MiniLM's 384 sentence
numbers (what Model L reads in vdos), so the map can be read by meaning as well as by words, and the two can be compared.

    /opt/homebrew/bin/python3 map.py        # writes map.json (3-D map) and map.npz (vectors)
"""
import ast
import io
import json
import math
import re
import sys
import time
import tokenize
import zlib
from collections import Counter
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
LVS_DIR = Path.home() / "sm code"                    # local copy of github.com/devkancheti4-design/live-vector-space
sys.path.insert(0, str(LVS_DIR))
import live_vector_space as lvs                     # noqa: E402  (features, project, nearest, DIMS)

STOP = {"the", "a", "an", "to", "my", "me", "please", "can", "you", "of", "for", "in", "on", "and", "is", "it", "what", "how",
        "i", "do", "this", "that", "with", "from", "up", "now", "will", "would", "could", "want", "some", "be", "are", "am", "at"}
KIND = {tokenize.NAME: "NAME", tokenize.NUMBER: "NUMBER", tokenize.OP: "OP", tokenize.COMMENT: "COMMENT", tokenize.STRING: "STRING"}


def functions_of(src):
    """[(name, first line, last line, source)] for every top-level function, decorator included"""
    lines = src.split("\n")
    out = []
    for node in ast.parse(src).body:
        if isinstance(node, ast.FunctionDef) and getattr(node, "decorator_list", None):
            first = min(d.lineno for d in node.decorator_list)
            out.append((node.name, first, node.end_lineno, "\n".join(lines[first - 1:node.end_lineno]), ast.get_docstring(node) or ""))
    return out


def tokens_of(code):
    toks = []
    for t in tokenize.generate_tokens(io.StringIO(code).readline):
        k = KIND.get(t.type)
        if k:
            toks.append((k, t.string))
    return toks


def vectorize(rows, df, n):
    """the Live Vector Space hashing (crc32 into 1024 numbers, signed, log weight times idf), with a fixed df so requests match"""
    X = np.zeros((len(rows), lvs.DIMS), dtype=np.float32)
    for i, row in enumerate(rows):
        for feat, weight in row.items():
            h = zlib.crc32(feat.encode())
            idf = math.log((1 + n) / (1 + df.get(feat, 0))) + 1.0
            X[i, h % lvs.DIMS] += (1.0 if h & 0x80000000 else -1.0) * math.log1p(weight) * idf
    norms = np.linalg.norm(X, axis=1, keepdims=True)
    norms[norms == 0] = 1.0
    return X / norms


def request_bag(text):
    """a plain request as a Live Vector Space bag: each word counts as a name part and as a docstring word"""
    bag = Counter()
    for w in re.findall(r"[a-z0-9]+", text.lower().replace("wi-fi", "wifi")):
        if len(w) < 2 or w in STOP:
            continue
        bag["sub:" + w] += 0.6
        bag["word:" + w] += 0.3
    return bag


def words_for_meaning(name, doc):
    return (name.replace("_", " ") + ". " + doc).strip()[:400]


def minilm(texts, batch=64):
    import os
    os.environ.setdefault("HF_HUB_OFFLINE", "1"); os.environ.setdefault("TRANSFORMERS_OFFLINE", "1")
    import torch
    from transformers import AutoModel, AutoTokenizer
    mid = "sentence-transformers/all-MiniLM-L6-v2"
    tok, mod = AutoTokenizer.from_pretrained(mid), AutoModel.from_pretrained(mid).eval()
    out = []
    with torch.no_grad():
        for i in range(0, len(texts), batch):
            b = tok([t.lower() for t in texts[i:i + batch]], truncation=True, max_length=64, padding=True, return_tensors="pt")
            h = mod(**b).last_hidden_state
            v = (h * b["attention_mask"][..., None]).sum(1) / b["attention_mask"].sum(1, keepdim=True)
            out.append(torch.nn.functional.normalize(v, dim=-1).numpy())
    return np.vstack(out).astype(np.float32)


def main():
    t0 = time.time()
    src = (HERE / "mac.py").read_text()
    inv = {f["name"]: f for f in json.loads((HERE / "inventory.json").read_text())["functions"]}
    fns = functions_of(src)
    rows = [lvs.features(tokens_of(code), 0) for _, _, _, code, _ in fns]
    df = Counter()
    for r in rows:
        df.update(r.keys())
    n = len(rows)
    X = vectorize(rows, df, n)
    coords, explained = lvs.project(X.astype(np.float64), [f[0] for f in fns], {})
    near = lvs.nearest(X.astype(np.float64), 5)
    t1 = time.time()
    S = minilm([words_for_meaning(name, doc) for name, _, _, _, doc in fns])
    sc, sexp = lvs.project(S.astype(np.float64), [f[0] for f in fns], {})
    t2 = time.time()
    items = []
    for i, (name, first, last, _, doc) in enumerate(fns):
        m = inv.get(name, {})
        items.append({"name": name, "kind": m.get("kind", "?"), "risk": m.get("risk", "?"), "app": m.get("app") or m.get("tool") or m.get("page") or m.get("place") or m.get("shortcut") or "",
                      "doc": doc.split("\n")[0][:160], "first": first, "last": last,
                      "xyz": [round(float(v), 4) for v in coords[i]], "meaning": [round(float(v), 4) for v in sc[i]],
                      "near": [fns[j][0] for j, _ in near[i]]})
    (HERE / "map.json").write_text(json.dumps({"made": time.strftime("%Y-%m-%d %H:%M"), "n": n, "explained": [round(e, 4) for e in explained],
                                               "meaning_explained": [round(e, 4) for e in sexp], "functions": items}))
    np.savez_compressed(HERE / "map.npz", lex=X, sem=S)
    (HERE / "map-df.json").write_text(json.dumps({"n": n, "df": df}))
    print(f"mapped {n} functions: Live Vector Space vectors + 3-D in {t1 - t0:.1f} s, MiniLM meaning in {t2 - t1:.1f} s")
    print("3-D keeps %.1f%% of the code-shape spread (%.1f%% of the meaning spread)" % (100 * sum(explained), 100 * sum(sexp)))


if __name__ == "__main__":
    main()
