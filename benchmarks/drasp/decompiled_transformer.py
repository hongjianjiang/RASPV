#!/usr/bin/env python3
"""Run the trained Tomita 7 transformer of Huang et al. on the counterexample of its decompiled program.

    git clone https://github.com/lacoco-lab/decompiling_transformers /tmp/decompiling_transformers
    python3 benchmarks/drasp/decompiled_transformer.py --models /tmp/decompiling_transformers/share/saved_models

The decompiled program benchmarks/drasp/decompiled/tomita-7.json rejects 1000000, a word of
Tomita 7 = 0*1*0*1*. This script runs their saved model bce_tomita7-@2l1h16d3lr01drop (a GPT-2
with a sigmoid output per symbol; config.json and model.safetensors) with NumPy alone and checks

  1. the forward pass: at every prefix of every word of the language up to length 12, the
     symbols with a positive logit are exactly the symbols that may come next;
  2. whether the model accepts 1000000 (every letter has a positive logit after its prefix, and
     the end symbol after the word);
  3. its verdicts on all words up to length 12 against the language;
  4. its logit of 0 after 1 0^k for every k that fits its learned positions;
  5. the number of learned positions of the models of all four decompiled programs.

The repository of Huang et al. has no licence file, so its models are not part of this artifact.
The results go to --out as JSON.
"""
import argparse
import itertools
import json
import struct
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / 'benchmarks/drasp/results/decompiled-transformer-20261228.json'
MODEL = 'bce_tomita7-@2l1h16d3lr01drop'
# The models of the four decompiled programs (benchmarks/drasp/decompiled/README.md).
MODELS = {'tomita-2': 'bce_tomita2-@1l1h16d3lr00drop', 'abcde-plus': 'bce_abcde-@1l1h16d3lr00drop',
          'abd-bc': 'bce_ab_d_bc-@1l1h16d3lr01drop', 'tomita-7': MODEL}


def load_safetensors(path):
    with open(path, 'rb') as f:
        n = struct.unpack('<Q', f.read(8))[0]
        header = json.loads(f.read(n))
        buf = f.read()
    dtypes = {'F32': np.float32, 'F16': np.float16, 'F64': np.float64, 'I64': np.int64}
    out = {}
    for k, v in header.items():
        if k != '__metadata__':
            a, b = v['data_offsets']
            out[k] = np.frombuffer(buf[a:b], dtype=dtypes[v['dtype']]).reshape(v['shape']).astype(np.float64)
    return out


def layer_norm(x, w, b, eps):
    m = x.mean(-1, keepdims=True)
    v = ((x - m) ** 2).mean(-1, keepdims=True)
    return (x - m) / np.sqrt(v + eps) * w + b


def gelu_new(x):
    return 0.5 * x * (1 + np.tanh(np.sqrt(2 / np.pi) * (x + 0.044715 * x ** 3)))


def forward(W, cfg, ids):
    """GPT-2 forward pass (eval mode): the logit of every vocabulary symbol at every position."""
    T, d, H = len(ids), cfg['n_embd'], cfg['n_head']
    hd, eps = d // H, cfg['layer_norm_epsilon']
    h = W['transformer.wte.weight'][ids] + W['transformer.wpe.weight'][:T]
    mask = np.tril(np.ones((T, T), bool))
    for layer in range(cfg['n_layer']):
        p = f'transformer.h.{layer}.'
        a = layer_norm(h, W[p + 'ln_1.weight'], W[p + 'ln_1.bias'], eps)
        q, k, v = np.split(a @ W[p + 'attn.c_attn.weight'] + W[p + 'attn.c_attn.bias'], 3, axis=-1)
        q, k, v = (x.reshape(T, H, hd).transpose(1, 0, 2) for x in (q, k, v))
        s = np.where(mask, q @ k.transpose(0, 2, 1) / np.sqrt(hd), -np.inf)
        s = np.exp(s - s.max(-1, keepdims=True))
        o = ((s / s.sum(-1, keepdims=True)) @ v).transpose(1, 0, 2).reshape(T, d)
        h = h + o @ W[p + 'attn.c_proj.weight'] + W[p + 'attn.c_proj.bias']
        m = layer_norm(h, W[p + 'ln_2.weight'], W[p + 'ln_2.bias'], eps)
        h = h + gelu_new(m @ W[p + 'mlp.c_fc.weight'] + W[p + 'mlp.c_fc.bias']) @ W[p + 'mlp.c_proj.weight'] \
            + W[p + 'mlp.c_proj.bias']
    h = layer_norm(h, W['transformer.ln_f.weight'], W['transformer.ln_f.bias'], eps)
    return h @ W.get('lm_head.weight', W['transformer.wte.weight']).T


def phase(word):
    """The state of the automaton of 0*1*0*1* after `word` (0 to 3), or None outside the language."""
    ph = 0
    for c in word:
        ph = {0: {0: 0, 1: 1}, 1: {0: 2, 1: 1}, 2: {0: 2, 1: 3}, 3: {0: None, 1: 3}}[ph][c]
        if ph is None:
            return None
    return ph


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n\n')[0])
    ap.add_argument('--models', type=Path, required=True, help="their share/saved_models")
    ap.add_argument('--out', type=Path, default=OUT)
    a = ap.parse_args()
    cfg = json.loads((a.models / MODEL / 'config.json').read_text())
    W = load_safetensors(a.models / MODEL / 'model.safetensors')
    BOS, EOS = cfg['bos_token_id'], cfg['eos_token_id']  # vocabulary 0, 1, bos, sep, eos, pad

    def accepts(word):
        L = forward(W, cfg, [BOS] + list(word))
        return all(L[i, word[i]] > 0 for i in range(len(word))) and L[len(word), EOS] > 0, L

    wrong_sets = prefixes = 0
    for n in range(13):
        for w in itertools.product([0, 1], repeat=n):
            if phase(w) is None:
                continue
            L = forward(W, cfg, [BOS] + list(w))
            for i in range(n + 1):
                true = {0: phase(w[:i]) != 3, 1: True, EOS: True}
                prefixes += 1
                wrong_sets += {s: L[i, s] > 0 for s in (0, 1, EOS)} != true
    ok, L = accepts([1, 0, 0, 0, 0, 0, 0])
    words = [w for n in range(13) for w in itertools.product([0, 1], repeat=n)]
    disagreements = [''.join(map(str, w)) for w in words if accepts(list(w))[0] != (phase(w) is not None)]
    ks = range(cfg['n_positions'] - 1)  # BOS, 1 and 0^k fill k + 2 of the n_positions positions
    logits0 = [float(forward(W, cfg, [BOS, 1] + [0] * k)[-1, 0]) for k in ks]
    res = {'model': MODEL, 'n_positions': cfg['n_positions'], 'prefixes': prefixes, 'wrong_sets': wrong_sets,
           'accepts_1000000': bool(ok), 'logits_0_after_1_0^k_k=0..6': [round(float(L[1 + k, 0]), 4) for k in range(7)],
           'words': len(words), 'disagreements': disagreements,
           'logit_0_after_1_0^k': {'k_max': ks[-1], 'min': round(min(logits0), 4), 'max': round(max(logits0), 4)},
           'n_positions_by_program': {n: json.loads((a.models / m / 'config.json').read_text())['n_positions']
                                      for n, m in MODELS.items()}}
    a.out.parent.mkdir(parents=True, exist_ok=True)
    a.out.write_text(json.dumps(res, indent=1) + '\n')
    print(f"forward pass: {wrong_sets} wrong next-symbol sets in {prefixes} prefixes of words of the language")
    print(f"accepts 1000000: {res['accepts_1000000']}; disagreements with 0*1*0*1* on all {len(words)} words up to "
          f"length 12: {len(disagreements)}; logit of 0 after 1 0^k for k <= {ks[-1]}: {res['logit_0_after_1_0^k']}")
    print(f"learned positions: {res['n_positions_by_program']}")
    print(f'wrote {a.out}')


if __name__ == '__main__':
    main()
