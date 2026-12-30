#!/usr/bin/env python3
"""Summary of runs/ (seeds 1-5, cluster), with seed 1 compared with the Mac run synth-variants-20261230/seed1."""
import collections, json, statistics as st
from pathlib import Path
W = Path(__file__).resolve().parent
MAC = W.parents[2] / 'learning/results/synth-variants-20261230/seed1'
S = {'PROVED': 'proved', 'NOT PROVED': 'refuted', 'UNKNOWN': 'unknown'}
D, SETS = ['rasp', 'rasp-l', 's-rasp'], ['classic', 'flare', 'expressivity', 'subregular']
runs = {}
for f in sorted((W / 'runs').glob('*.jsonl')):
    runs[tuple(f.name[:-6].split('.'))] = [json.loads(x) for x in f.open()]
assert len(runs) == 225 and all([r['seed'] for r in v] == [1, 2, 3, 4, 5] for v in runs.values())
o = lambda r: S.get(r['outcome'], 'error')
print('| set | dialect | languages | proved | refuted | unknown | errors | in >= 1 seed | in all 5 | proved in round 1 | median s | max s |')
print('|' + '---|' * 12)
for s in SETS + ['all']:
    for d in D:
        v = [x for k, x in runs.items() if k[1] == d and s in (k[0], 'all')]
        a = [r for x in v for r in x]; c = collections.Counter(map(o, a)); t = [r['seconds'] for r in a]
        print(f"| {s} | {d} | {len(v)} | {c['proved']} | {c['refuted']} | {c['unknown']} | {c['error']} | "
              f"{sum(any(o(r) == 'proved' for r in x) for x in v)} | {sum(all(o(r) == 'proved' for r in x) for x in v)} | "
              f"{sum(o(r) == 'proved' and len(r['log']) == 1 for r in a)} | {st.median(t):.1f} | {max(t):.0f} |")
print('\nFirst-round verdicts:')
for d in D:
    print(f"- {d}:", dict(collections.Counter(S.get(r['log'][0].get('verify'), str(r['log'][0].get('verify'))) if r['log'] else 'no round' for k, x in runs.items() if k[1] == d for r in x)))
print('\nProved seeds out of 5, languages that are not proved in all five seeds with all dialects:\n\n| set | language | ' + ' | '.join(D) + ' |\n|' + '---|' * 5)
for s, l in sorted({(k[0], k[2]) for k in runs}, key=lambda x: (SETS.index(x[0]), x[1])):
    n = [sum(o(r) == 'proved' for r in runs[s, d, l]) for d in D]
    if n != [5, 5, 5]: print(f'| {s} | {l} | ' + ' | '.join(map(str, n)) + ' |')
print('\nUnknown runs (no_difference_up_to is a bounded agreement, no proof):')
for k, x in sorted(runs.items()):
    for r in x:
        if o(r) == 'unknown': print('-', *k, f"seed {r['seed']}, round {len(r['log'])}, {r['seconds']:.0f} s, no difference up to", [y['no_difference_up_to'] for y in r['log'] if 'no_difference_up_to' in y])
print('\nSeed 1, Mac against cluster:')
same = diff = 0
for k, x in sorted(runs.items()):
    m = json.loads((MAC / ('.'.join(k) + '.jsonl')).open().readline()); r = x[0]
    key = lambda q: (o(q), q['rounds'], q['counterexamples'])
    if key(m) == key(r): same += 1
    else:
        diff += 1; print('-', *k, 'Mac', o(m), m['rounds'], f"{m['seconds']:.0f} s", '| cluster', o(r), r['rounds'], f"{r['seconds']:.0f} s")
print(f'same outcome, rounds and counterexamples: {same}; different: {diff}')
