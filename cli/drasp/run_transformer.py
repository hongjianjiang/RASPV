#!/usr/bin/env python3
"""Run a transformer written by `raspv drasp compile --out MODEL.npz` on words, with NumPy only.

    python3 cli/drasp/run_transformer.py MODEL.npz WORD...

Prints true or false per word. Symbols are single characters, or separated by spaces; "" is the empty word.
"""
import json
import sys

import numpy as np


def logits(z, meta, letters):
    ids = [0] + [meta['alphabet'].index(a) + 1 for a in letters]
    t = len(ids)
    x = z['token_embed'][ids]
    if 'pos_embed' in z:
        x = x + z['pos_embed'][:t]
    mask = np.tril(np.ones((t, t), bool))
    for i, heads in enumerate(meta['heads']):
        y = 0
        for j in range(heads):
            w = {n: z[f'layer_{i}/head_{j}/{n}'] for n in ('query', 'key', 'value', 'out')}
            a = (x @ w['query']) @ (x @ w['key']).T / np.sqrt(w['query'].shape[1])
            a = np.where(mask, a, -np.inf)
            a = np.exp(a - a.max(-1, keepdims=True))
            y = y + a / a.sum(-1, keepdims=True) @ (x @ w['value']) @ w['out']
        x = x + y
        if f'layer_{i}/mlp/in' in z:
            x = x + np.maximum(x @ z[f'layer_{i}/mlp/in'], 0) @ z[f'layer_{i}/mlp/out']
    return x @ z['unembed']


def accepts(z, meta, word):
    letters = word.split() if ' ' in word else list(word)
    if len(letters) > meta['max_length']:
        sys.exit(f"{word}: longer than {meta['max_length']} letters, the length the model was compiled for")
    if any(a not in meta['alphabet'] for a in letters):
        sys.exit(f"{word}: letters must be from {' '.join(meta['alphabet'])}")
    y = logits(z, meta, letters)
    if meta['end'] is None:
        return y[-1, 0] > 0
    return all(y[i, meta['outputs'].index(a)] > 0 for i, a in enumerate(letters + [meta['end']]))


if __name__ == '__main__':
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    with np.load(sys.argv[1]) as f:
        z = {k: f[k] for k in f.files}
    meta = json.loads(z.pop('meta').tobytes())
    for word in sys.argv[2:]:
        print('true' if accepts(z, meta, word) else 'false')
