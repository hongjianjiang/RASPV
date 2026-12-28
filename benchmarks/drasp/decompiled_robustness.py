#!/usr/bin/env python3
"""Check that the verdicts on the decompiled programs survive the errors of reading their heatmaps.

    python3 benchmarks/drasp/decompiled_robustness.py

The values of benchmarks/drasp/decompiled/*.json were read from the colours of the heatmaps of
Huang et al. Most cells fit one integer exactly; the key vector of abd-bc (error about 0.3) and
the first selector of tomita-7 (error about 1) do not (see the README there). This script, in
NumPy and exact rational arithmetic and independent of RASPV, checks

  * tomita-2, abcde-plus: every logit is one matrix entry plus the bias; the smallest of them in
    absolute value (a reading error below it cannot change a verdict);
  * tomita-7: the verdicts on all words up to length 7 for the decoded matrix, the 512 corners of
    the box of +-1 around every entry of the first selector and 2,000 random points in it, with
    weights rounded as RASPV rounds them (4 significant digits) and unrounded; and an interval
    bound, over the whole box and for both kinds of weights, on the logit of a (0) after b a^5,
    the prefix of 1000000 at which the program fails; and, in exact arithmetic with rounded
    weights, why it fails: on b^m a^k (1^m 0^k) with m <= 10 and k <= 30, every weight of the
    second selector is 1, so the second aggregate is a plain average and the logit of a is
    (7(m+1) - 3k)/(m+1+k) up to 1e-11;
  * abd-bc: the first m for which a word a^m d x (x empty or a letter) gets a wrong verdict, for
    the decoded key vector and the 32 corners of the box of +-0.3 around every entry, with
    rounded and unrounded weights, and the limit of the logit of c after a^m d (it does not
    depend on the key vector).

The results go to --out as JSON.
"""
import argparse
import itertools
import json
import math
import re
from decimal import ROUND_HALF_EVEN, Decimal, getcontext
from fractions import Fraction
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
DIR = ROOT / 'benchmarks/drasp/decompiled'
OUT = ROOT / 'benchmarks/drasp/results/decompiled-robustness-20261228.json'
LN10 = math.log(10.0)


def log_round(L, digits):
    """ln of exp(L) rounded half-even to `digits` significant digits (RASPV's Rat.exp), elementwise."""
    L = np.asarray(L, float)
    out = np.full(L.shape, -np.inf)
    fin = np.isfinite(L)
    e = L[fin] / LN10
    k = np.floor(e)
    m = np.round(np.power(10.0, e - k) * 10 ** (digits - 1))
    over = m >= 10 ** digits
    m = np.where(over, 10 ** (digits - 1), m)
    k = np.where(over, k + 1, k)
    out[fin] = np.log(m) + (k - (digits - 1)) * LN10
    return out


def single_entries(p):
    assert p['ops'] == [] and len(p['next']['terms']) == 1 and p['next']['terms'][0]['input'] == 'token'
    P = np.array(p['next']['terms'][0]['matrix'], float)
    return float(np.abs(P + np.array(p['next']['bias'], float)).min())


class Tomita7:
    TOK = {'a': 1, 'b': 2}  # 0 is BOS

    def __init__(self, p):
        o = p['ops']
        assert [x.get('select') or x.get('aggregate') for x in o] == ['s1', 'a1', 's2', 'a2']
        assert (o[0]['query'], o[0]['key'], o[1]['value']) == ('token', 'token', 'token')
        assert (o[2]['query'], o[2]['key'], o[3]['value']) == ('token', 'a1', 'a1')
        assert p['next']['terms'][0]['input'] == 'a2' and p['next']['outputs'] == ['a', 'b', 'eos']
        b1, b2 = o[0]['logits']['bilinear'], o[2]['logits']['bilinear']
        self.A1, self.A2 = np.array(b1['matrix'], float), np.array(b2['matrix'], float)
        self.sc1, self.sc2 = float(Fraction(b1['scale'])), float(Fraction(b2['scale']))
        self.d1, self.d2 = b1['digits'], b2['digits']
        self.P, self.b = np.array(p['next']['terms'][0]['matrix'], float), np.array(p['next']['bias'], float)

    def run(self, A1s, word, rounded=True):
        """Accept or reject `word` for every first-selector matrix in A1s (S x 3 x 3); logits S x n x 3."""
        toks = [0] + [self.TOK[c] for c in word]
        n, S = len(toks), A1s.shape[0]
        a1 = np.zeros((S, n, 3))
        for i in range(n):
            L = A1s[:, toks[i], :] * self.sc1
            if rounded:
                L = log_round(L, self.d1)
            cnt = np.bincount(toks[:i + 1], minlength=3).astype(float)
            lt = np.where(cnt > 0, np.log(np.maximum(cnt, 1.0)) + L, -np.inf)
            ex = np.exp(lt - lt.max(axis=1, keepdims=True))
            a1[:, i, :] = ex / ex.sum(axis=1, keepdims=True)
        a2 = np.zeros((S, n, 3))
        for i in range(n):
            Lj = self.sc2 * (a1[:, :i + 1, :] @ self.A2[toks[i]])  # q^T A k with q the one-hot query token
            if rounded:
                Lj = log_round(Lj, self.d2)
            w = np.exp(Lj - Lj.max(axis=1, keepdims=True))
            a2[:, i, :] = (w[:, :, None] * a1[:, :i + 1, :]).sum(axis=1) / w.sum(axis=1)[:, None]
        lg = a2 @ self.P + self.b
        ok = np.ones(S, bool)
        for i in range(n - 1):
            ok &= lg[:, i, toks[i + 1] - 1] > 0
        ok &= lg[:, n - 1, 2] > 0
        return ok, lg

    def bound(self, word, i, col, delta, r):
        """Bounds of the logit of output column `col` at position i of `word` over the box of +-delta
        around every entry of the first selector, every weight widened by the relative error r."""
        toks = [0] + [self.TOK[c] for c in word]
        lo1, hi1 = [], []
        for j in range(i + 1):
            q, cnt = toks[j], np.bincount(toks[:j + 1], minlength=3)
            whi = np.exp((self.A1[q] + delta) * self.sc1) * (1 + r)
            wlo = np.exp((self.A1[q] - delta) * self.sc1) * (1 - r)
            lo, hi = np.zeros(3), np.zeros(3)
            for t in range(3):
                if cnt[t]:
                    rest_lo = sum(cnt[s] * wlo[s] for s in range(3) if s != t)
                    rest_hi = sum(cnt[s] * whi[s] for s in range(3) if s != t)
                    hi[t] = cnt[t] * whi[t] / (cnt[t] * whi[t] + rest_lo)
                    lo[t] = cnt[t] * wlo[t] / (cnt[t] * wlo[t] + rest_hi)
            lo1.append(lo)
            hi1.append(hi)
        coef = self.A2[toks[i]] * self.sc2
        Wlo, Whi = [], []
        for j in range(i + 1):
            lmin = sum(c * (lo1[j][t] if c >= 0 else hi1[j][t]) for t, c in enumerate(coef))
            lmax = sum(c * (hi1[j][t] if c >= 0 else lo1[j][t]) for t, c in enumerate(coef))
            Wlo.append(math.exp(lmin) * (1 - r))
            Whi.append(math.exp(lmax) * (1 + r))
        a2lo = [sum(Wlo[j] * lo1[j][t] for j in range(i + 1)) / sum(Whi) for t in range(3)]
        a2hi = [sum(Whi[j] * hi1[j][t] for j in range(i + 1)) / sum(Wlo) for t in range(3)]
        pc = self.P[:, col]
        return (self.b[col] + sum(c * (a2lo[t] if c >= 0 else a2hi[t]) for t, c in enumerate(pc)),
                self.b[col] + sum(c * (a2hi[t] if c >= 0 else a2lo[t]) for t, c in enumerate(pc)))


def tomita7(p, seed=1, random_points=2000):
    t = Tomita7(p)
    member = lambda w: re.fullmatch(r'a*b*a*b*', w) is not None
    words = [''.join(x) for n in range(8) for x in itertools.product('ab', repeat=n)]
    corners = np.array(list(itertools.product([-1.0, 1.0], repeat=9))).reshape(-1, 3, 3)
    rng = np.random.default_rng(seed)
    samples = np.concatenate([t.A1[None], t.A1 + corners, t.A1 + rng.uniform(-1, 1, (random_points, 3, 3))])
    res = {'readings': len(samples), 'words': len(words), 'max_length': 7}
    for rounded in (True, False):
        wrong = {w: t.run(samples, w, rounded)[0] != member(w) for w in words}
        short = sum(wrong[w].astype(int) for w in words if len(w) <= 6)
        res['rounded' if rounded else 'unrounded'] = {
            'decoded_wrong': [w for w in words if wrong[w][0]],
            'readings_with_wrong_word_up_to_6': int((short > 0).sum()),
            'readings_rejecting_baaaaaa': int(wrong['baaaaaa'].sum()),
            'length_7_wrong_on_every_reading': [w for w in words if len(w) == 7 and wrong[w].all()],
            'length_7_wrong_on_some_reading': [w for w in words if len(w) == 7 and wrong[w].any()]}
    res['decoded_logit'] = float(t.run(t.A1[None], 'baaaaaa')[1][0, 6, 0])
    res['interval_logit'] = list(t.bound('baaaaaa', 6, 0, delta=1.0, r=5e-4))
    return res


def exp_round(x, digits):
    """e^x for a Fraction x, rounded half-even to `digits` significant digits (RASPV's Rat.exp)."""
    e = (Decimal(x.numerator) / Decimal(x.denominator)).exp()
    return Fraction(e.quantize(Decimal(1).scaleb(e.adjusted() - digits + 1), rounding=ROUND_HALF_EVEN))


def tomita7_runs(p, max_ones=10, max_zeros=30):
    """Why the decoded tomita-7 program rejects 1000000, in exact arithmetic with rounded weights.

    On b^m a^k (1^m 0^k, m >= 1), s1 makes every a attend to the b's, so a1 is the one-hot vector
    of b at each a and that of BOS at BOS and at each b; no a1 has a noticeable share of a or b, so
    every weight of s2 rounds to 1 and a2 is the plain average (m+1, 0, k)/(m+1+k). The logit of a
    is then (7(m+1) - 3k)/(m+1+k). This checks how far a1 and the logit are from these values for
    1 <= m <= max_ones and 0 <= k <= max_zeros, and that a is forbidden iff 3k >= 7(m+1)."""
    getcontext().prec = 80
    o = p['ops']
    b1, b2 = o[0]['logits']['bilinear'], o[2]['logits']['bilinear']
    A1, A2, P, c = b1['matrix'], b2['matrix'], p['next']['terms'][0]['matrix'], p['next']['bias']
    sc1, sc2 = Fraction(b1['scale']), Fraction(b2['scale'])
    W1 = [[exp_round(Fraction(A1[q][k]) * sc1, b1['digits']) for k in range(3)] for q in range(3)]
    dev_a1, dev_logit, s2_weights, rule, at = Fraction(0), Fraction(0), set(), True, {}
    for m in range(1, max_ones + 1):
        toks = [0] + [2] * m + [1] * max_zeros
        a1 = []
        for i, q in enumerate(toks):
            v = [Fraction(0)] * 3
            for j in range(i + 1):
                v[toks[j]] += W1[q][toks[j]]
            a1.append([x / sum(v) for x in v])
            ideal = (0, 0, 1) if q == 1 else (1, 0, 0)
            dev_a1 = max(dev_a1, max(abs(x - y) for x, y in zip(a1[-1], ideal)))
        for k in range(max_zeros + 1):
            i, q = m + k, toks[m + k]
            w = [exp_round(sc2 * sum(A2[q][t] * a1[j][t] for t in range(3)), b2['digits']) for j in range(i + 1)]
            s2_weights |= set(w)
            a2 = [sum(w[j] * a1[j][t] for j in range(i + 1)) / sum(w) for t in range(3)]
            logit = c[0] + sum(P[t][0] * a2[t] for t in range(3))
            dev_logit = max(dev_logit, abs(logit - Fraction(7 * (m + 1) - 3 * k, m + 1 + k)))
            rule &= (logit <= 0) == (3 * k >= 7 * (m + 1))
            if (m, k) == (1, 5):
                at = {'a2_after_baaaaa': [float(x) for x in a2], 'logit_after_baaaaa': float(logit)}
    return {'max_ones': max_ones, 'max_zeros': max_zeros, 'first_selector_logits_of_a': [float(Fraction(x) * sc1) for x in A1[1]],
            'second_selector_scale_times_entry': float(sc2 * A2[1][1]), 'max_deviation_a1': float(dev_a1),
            's2_weights': sorted(float(x) for x in s2_weights), 'max_deviation_logit': float(dev_logit),
            'forbids_a_iff_3k_ge_7(m+1)': rule, **at}


def abd_bc(p):
    getcontext().prec = 60
    o = p['ops']
    assert [x.get('select') or x.get('aggregate') for x in o] == ['s1', 'a1'] and o[0]['key'] == 'token'
    assert 'query' not in o[0] and o[1]['value'] == 'token' and p['next']['terms'][0]['input'] == 'a1'
    assert p['next']['outputs'] == ['a', 'b', 'c', 'd', 'eos']
    b = o[0]['logits']['bilinear']
    kb, scale, digits = [Decimal(str(x)) for x in b['key_bias']], Fraction(b['scale']), b['digits']
    P, bias = p['next']['terms'][0]['matrix'], p['next']['bias']
    COL, ROW = {'a': 0, 'b': 1, 'c': 2, 'd': 3, 'eos': 4}, {'BOS': 0, 'a': 1, 'b': 2, 'c': 3, 'd': 4}
    # The shares of a1 sum to 1, so the logit of a column is positive iff sum_t n_t w_t (P[t] + bias) > 0.
    cf = [[Fraction(P[t][c] + bias[c]) for c in range(5)] for t in range(5)]

    def weights(key, rounded):
        out = []
        for x in key:
            e = (x * Decimal(scale.numerator) / Decimal(scale.denominator)).exp()
            out.append(Fraction(e.quantize(Decimal(1).scaleb(e.adjusted() - digits + 1), rounding=ROUND_HALF_EVEN))
                       if rounded else Fraction(e))
        return out

    def conditions(x, w):
        """The conditions alpha + beta m > 0 under which a^m d x is accepted ('m1': only for m >= 1)."""
        def lin(counts, extra_a, col):
            a0 = sum(n * w[ROW[t]] * cf[ROW[t]][COL[col]] for t, n in counts.items())
            return a0 + extra_a * w[1] * cf[1][COL[col]], w[1] * cf[1][COL[col]]
        conds = [(*lin({'BOS': 1}, 0, 'a'), 'm1'), (*lin({'BOS': 1}, -1, 'a'), 'm1'), (*lin({'BOS': 1}, 0, 'd'), 'all')]
        if x:
            conds.append((*lin({'BOS': 1, 'd': 1}, 0, x), 'all'))
        end = {'BOS': 1, 'd': 1 + (x == 'd')}
        if x in ('b', 'c'):
            end[x] = 1
        conds.append((*lin(end, 1 if x == 'a' else 0, 'eos'), 'all'))
        return conds

    def accepts(x, w, m):
        return all(al + be * m > 0 for al, be, when in conditions(x, w) if when == 'all' or m >= 1)

    def first_wrong(x, w):
        member = x in ('', 'b', 'c')
        cands = {0, 1, 2}
        for al, be, _ in conditions(x, w):
            if be and -al / be >= 0:
                f = math.floor(-al / be)
                cands |= {f, f + 1, f + 2}
        return next((m for m in sorted(cands) if accepts(x, w, m) != member), None)

    def first(key, rounded):
        w = weights(key, rounded)
        by = {x: first_wrong(x, w) for x in ('', 'a', 'b', 'c', 'd')}
        m = min(v for v in by.values() if v is not None)
        return m, [x or 'end' for x, v in by.items() if v == m]

    w = weights(kb, True)
    res = {'decoded_weights': [float(v) for v in w],
           'decoded_probes': {f'a^{m} d {x}'.strip(): accepts(x, w, m)
                              for m, x in [(27355115, 'a'), (27355116, 'a'), (29900000, 'c')]},
           'decoded_first_wrong': first(kb, True)[0], 'decoded_first_wrong_x': first(kb, True)[1],
           'limit_logit_c_after_a^m_d': str(cf[1][2])}
    for rounded in (True, False):
        firsts = [first([k + Decimal('0.3') * s for k, s in zip(kb, sg)], rounded)
                  for sg in itertools.product([-1, 1], repeat=5)]
        tag = '' if rounded else '_unrounded'
        res['first_wrong_min' + tag] = min(m for m, _ in firsts)
        res['first_wrong_max' + tag] = max(m for m, _ in firsts)
        res['first_wrong_x' + tag] = sorted({x for _, xs in firsts for x in xs})
    return res


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n\n')[0])
    ap.add_argument('--out', type=Path, default=OUT)
    a = ap.parse_args()
    prog = {n: json.loads((DIR / f'{n}.json').read_text()) for n in ('tomita-2', 'abcde-plus', 'abd-bc', 'tomita-7')}
    res = {'tomita-2': {'smallest_abs_logit': single_entries(prog['tomita-2'])},
           'abcde-plus': {'smallest_abs_logit': single_entries(prog['abcde-plus'])},
           'tomita-7': tomita7(prog['tomita-7']), 'abd-bc': abd_bc(prog['abd-bc'])}
    res['tomita-7']['runs'] = tomita7_runs(prog['tomita-7'])
    a.out.parent.mkdir(parents=True, exist_ok=True)
    a.out.write_text(json.dumps(res, indent=1) + '\n')
    t7, ab = res['tomita-7'], res['abd-bc']
    print(f"tomita-2, abcde-plus: smallest |logit| {res['tomita-2']['smallest_abs_logit']:g}, "
          f"{res['abcde-plus']['smallest_abs_logit']:g}")
    for k in ('rounded', 'unrounded'):
        print(f"tomita-7 ({k}): baaaaaa wrong on {t7[k]['readings_rejecting_baaaaaa']} of {t7['readings']} readings; "
              f"readings with a wrong word up to length 6: {t7[k]['readings_with_wrong_word_up_to_6']}; length 7 wrong "
              f"on every reading {t7[k]['length_7_wrong_on_every_reading']}, on some {t7[k]['length_7_wrong_on_some_reading']}")
    print(f"tomita-7: logit of a after b a^5 {t7['decoded_logit']:.6f}; over the box in "
          f"[{t7['interval_logit'][0]:.6f}, {t7['interval_logit'][1]:.6f}]")
    r = t7['runs']
    print(f"tomita-7 on b^m a^k, m <= {r['max_ones']}, k <= {r['max_zeros']}: a1 off one-hot by at most "
          f"{r['max_deviation_a1']:.1e}; s2 weights {r['s2_weights']}; logit of a off (7(m+1)-3k)/(m+1+k) by at most "
          f"{r['max_deviation_logit']:.1e}; a forbidden iff 3k >= 7(m+1): {r['forbids_a_iff_3k_ge_7(m+1)']}")
    print(f"abd-bc: first wrong m {ab['decoded_first_wrong']:,} ({ab['decoded_first_wrong_x']}); over the box "
          f"{ab['first_wrong_min']:,} to {ab['first_wrong_max']:,} (unrounded {ab['first_wrong_min_unrounded']:,} to "
          f"{ab['first_wrong_max_unrounded']:,}); limit logit of c after a^m d {ab['limit_logit_c_after_a^m_d']}")
    print(f'wrote {a.out}')


if __name__ == '__main__':
    main()
