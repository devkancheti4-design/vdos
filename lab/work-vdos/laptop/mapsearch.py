"""mapsearch.py - read the 3-D map of the Mac: find the functions in mac.py nearest to a plain request.

  words    the Live Vector Space way: the request's words as a hashed TF-IDF vector, cosine to every function (the cheap map)
  meaning  MiniLM's sentence numbers of the request against each function's name + docstring (what Model L reads in vdos)
  both     the two rankings fused (reciprocal rank), so a function near on words and on meaning comes first
The exact lookup is `code(name)`: the function's own lines in mac.py.
"""
import json
from pathlib import Path

import numpy as np

import map as M

HERE = Path(__file__).resolve().parent
_state = {}


def load():
    if not _state:
        m = json.loads((HERE / "map.json").read_text())
        z = np.load(HERE / "map.npz")
        d = json.loads((HERE / "map-df.json").read_text())
        _state.update(map=m, names=[f["name"] for f in m["functions"]], lex=z["lex"], sem=z["sem"], df=d["df"], n=d["n"],
                      src=(HERE / "mac.py").read_text().split("\n"))
    return _state


def _model():
    if "model" not in _state:
        import os
        os.environ.setdefault("HF_HUB_OFFLINE", "1"); os.environ.setdefault("TRANSFORMERS_OFFLINE", "1")
        import torch
        from transformers import AutoModel, AutoTokenizer
        mid = "sentence-transformers/all-MiniLM-L6-v2"
        _state["model"] = (AutoTokenizer.from_pretrained(mid), AutoModel.from_pretrained(mid).eval(), torch)
    return _state["model"]


def meaning_vec(text):
    tok, mod, torch = _model()
    with torch.no_grad():
        b = tok([text.lower()], truncation=True, max_length=64, return_tensors="pt")
        h = mod(**b).last_hidden_state
        v = (h * b["attention_mask"][..., None]).sum(1) / b["attention_mask"].sum(1, keepdim=True)
        return torch.nn.functional.normalize(v, dim=-1)[0].numpy()


def scores(text, mode="both", parts=None):
    s = load()
    lex = s["lex"] @ M.vectorize([M.request_bag(text)], s["df"], s["n"])[0]
    if parts is not None:
        parts["words"] = lex
    if mode == "words":
        return lex
    sem = s["sem"] @ meaning_vec(text)
    if parts is not None:
        parts["meaning"] = sem
    if mode == "meaning":
        return sem
    rank = np.empty(len(lex)); rank[np.argsort(-lex)] = np.arange(len(lex))
    rsem = np.empty(len(sem)); rsem[np.argsort(-sem)] = np.arange(len(sem))
    return 1.0 / (60 + rank) + 1.0 / (60 + rsem)


def search(text, mode="both", k=8, runnable_only=False):
    s = load()
    parts = {}
    sc = scores(text, mode, parts)
    order = np.argsort(-sc)
    out = []
    for i in order:
        f = s["map"]["functions"][int(i)]
        if runnable_only and f["risk"] == "never":
            continue
        out.append({**{k2: f[k2] for k2 in ("name", "kind", "risk", "app", "doc", "xyz", "meaning")}, "i": int(i), "score": round(float(sc[i]), 4),
                    "words_score": round(float(parts["words"][i]), 4) if "words" in parts else None,
                    "meaning_score": round(float(parts["meaning"][i]), 4) if "meaning" in parts else None})
        if len(out) >= k:
            break
    return out


def code(name):
    s = load()
    for f in s["map"]["functions"]:
        if f["name"] == name:
            return "\n".join(s["src"][f["first"] - 1:f["last"]])
    return None
