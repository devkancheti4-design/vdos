#!/usr/bin/env python3
"""vdos-embed (MiniLM): one line of text in, 384 sentence numbers out (all-MiniLM-L6-v2, from the local cache, offline), or NONE.
Apple's on-device sentence numbers (embed.swift) grouped only 28.7% of the book's phrasings with their own command; this model 72.5%."""
import os, sys
os.environ.setdefault('HF_HUB_OFFLINE', '1'); os.environ.setdefault('TRANSFORMERS_OFFLINE', '1')
import torch
from transformers import AutoModel, AutoTokenizer
torch.set_num_threads(2)
MID = 'sentence-transformers/all-MiniLM-L6-v2'
tok, mod = AutoTokenizer.from_pretrained(MID), AutoModel.from_pretrained(MID).eval()
for line in sys.stdin:
    t = line.strip().lower()
    if not t:
        print('NONE', flush=True); continue
    with torch.no_grad():
        b = tok([t], truncation=True, max_length=64, return_tensors='pt')
        h = mod(**b).last_hidden_state
        v = (h * b['attention_mask'][..., None]).sum(1) / b['attention_mask'].sum(1, keepdim=True)
        v = torch.nn.functional.normalize(v, dim=-1)[0].tolist()
    print(' '.join(f'{x:.6f}' for x in v), flush=True)
