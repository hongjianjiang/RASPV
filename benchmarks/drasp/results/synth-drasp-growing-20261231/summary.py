#!/usr/bin/env python3
"""The tables of README.md from the records of this folder; the old learner on the 75 languages is ../synth-drasp-bottom-up-cluster-20261231."""
import collections, json, statistics
from pathlib import Path
HERE = Path(__file__).resolve().parent
OLD = HERE.parent / 'synth-drasp-bottom-up-cluster-20261231'
NAME = {'PROVED': 'proved', 'NOT PROVED': 'refuted'}


def rows(files):
    return [json.loads(l) for f in files for l in f.read_text().splitlines()]


def load(d):
    return {(r['language'], r['seed']): r for r in rows((d / 'runs').glob('*.jsonl'))}


def after(files):  # Eldarica and Z3 on what the loop left undecided
    return {(r['id'].rsplit('.s', 1)[0], int(r['id'].rsplit('.s', 1)[1])): {'PROVED': 'proved', 'REFUTED': 'refuted'}.get(r['verdict'], 'undecided')
            for r in rows(files) if r['check'] == 'chc'}


def show(name, v, runs=None):
    c, by = collections.Counter(v.values()), collections.Counter(k[0] for k, x in v.items() if x == 'proved')
    n = max(k[1] for k in v)
    t = f"; median {statistics.median(r['seconds'] for r in runs.values()):.1f} s" if runs else ''
    print(f"  {name:34} {len(v):3} runs: {c['proved']:3} proved {c['refuted']:3} refuted {c['undecided']:2} undecided; "
          f"languages {len(by):2}, every seed {sum(x == n for x in by.values()):2}{t}")


def compare(a, b):
    p = lambda v: {k for k, x in v.items() if x == 'proved'}
    print(f'    gained {len(p(b) - p(a))}, lost {sorted(p(a) - p(b))}')


verdicts = lambda runs: {k: NAME.get(r['outcome'], 'undecided') for k, r in runs.items()}
print('75 known languages, seeds 1-5')
old, new = load(OLD), load(HERE / 'known75')
o, n = verdicts(old), verdicts(new)
show('bottom-up (cluster), loop', o, old); show('growing (Mac), loop', n, new); compare(o, n)
o2, n2 = {**o, **after((OLD / 'after').glob('*.jsonl'))}, {**n, **after((HERE / 'after').glob('known75.*.jsonl'))}
show('bottom-up, after Eldarica and Z3', o2); show('growing, after Eldarica and Z3', n2); compare(o2, n2)
print('    not proved:', [f'{l}.s{s} {x}' for (l, s), x in sorted(n2.items()) if x != 'proved'])
print('75 known languages, seed 1, as the loop ends')
one = lambda r: {k: x for k, x in r.items() if k[1] == 1}
for name, r in (('bottom-up, 0 words (cluster)', one(old)), ('bottom-up, 40 words', load(HERE / 'known75-bottom-up-40')),
                ('growing, 0 words', load(HERE / 'known75-growing-0')), ('growing, 40 words', one(new))):
    show(name, verdicts(r), r)
print('44 new languages, seeds 1-5')
N = {c: load(HERE / 'new44' / c) for c in ('bottom-up-0', 'bottom-up-40', 'growing-0', 'growing-40')}
for c, r in N.items():
    show(c, verdicts(r), r)
    if c != 'bottom-up-0':
        compare(verdicts(N['bottom-up-0']), verdicts(r))
print('  proved runs of 5:', ', '.join(N))
for l in sorted({l for l, _ in N['growing-40']}):
    v = [sum(verdicts(r)[l, s] == 'proved' for s in range(1, 6)) for r in N.values()]
    if v != [5] * 4:
        print(f'    {l:8} {v}')
print('44 new languages, seed 1: the two-layer learner')
T = verdicts(load(HERE / 'new44/template'))
show('template', T, load(HERE / 'new44/template'))
for c in ('bottom-up-0', 'growing-40'):
    v = verdicts(one(N[c])); show(c, v, one(N[c])); compare(T, v)
print('30 rounds, growing with 40 words, only languages that 10 rounds did not prove for every seed')
r = load(HERE / 'rounds30')
for l in sorted({l for l, _ in r}):
    print(f"  {l:9} proved {sum(x['outcome'] == 'PROVED' for k, x in r.items() if k[0] == l)} of 5, rounds {[r[l, s]['rounds'] for s in range(1, 6)]}")
