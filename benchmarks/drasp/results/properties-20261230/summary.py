#!/usr/bin/env python3
"""Verdicts of checks.jsonl by relation and recorded outcome, consistency with the recorded verdicts, and what the checks
say about the undecided runs. A solver's PROVED or a confirmed word decides a check; later routes fill in what is open.
Run from the root of the repository. Exits with 1 on a contradiction."""
import collections, glob, json, sys
from pathlib import Path
HERE = Path(__file__).resolve().parent
RUNS = Path('benchmarks/learning/results/synth-drasp-only-20261229')
horn = {r['id']: r for r in map(json.loads, open('benchmarks/drasp/results/chc-build2-20261229/B-chc-nosearch.jsonl'))}
RECORDED = {}  # (set, language, seed) -> outcome of the paper: the loop, then Eldarica and Z3 on what it leaves undecided
for f in sorted(RUNS.glob('*.jsonl')):
    s, _, l = f.name[:-6].split('.')
    for r in map(json.loads, f.open()):
        RECORDED[s, l, r['seed']] = horn[f"{l}.s{r['seed']}"]['verdict'] if r['outcome'] == 'UNKNOWN' else r['outcome']
NAMES = {'PROVED': 'proved', 'NOT PROVED': 'refuted', 'UNKNOWN': 'undecided'}
best, alarms, contexts = {}, [], collections.Counter()
for r in map(json.loads, (HERE / 'checks.jsonl').open()):
    k = (r['set'], r['language'], r['seed'], r['relation'])
    if r['verdict'] == 'ERROR': alarms.append(('error', r)); continue
    if k in best and {best[k]['verdict'], r['verdict']} == {'PROVED', 'REFUTED'}: alarms.append(('two routes disagree', k))
    if r['verdict'] == 'REFUTED' and not (r['counterexample'] and r['interpreter']): alarms.append(('refuted without a confirmed word', k))
    if k not in best or best[k]['verdict'] == 'UNKNOWN': best[k] = r
how = lambda r: r['verdict'] if r['verdict'] == 'UNKNOWN' else f"{r['verdict']} by {'search' if r['by'] == 'search' else 'solver'}"
RELS = ['empty', 'universal', 'subset', 'superset']
print('recorded  relation   ' + '  '.join(['PROVED by search', 'PROVED by solver', 'REFUTED by search', 'REFUTED by solver', 'UNKNOWN', 'not run'][1:]))
for o in ('PROVED', 'NOT PROVED', 'UNKNOWN'):
    ks = [k for k, v in RECORDED.items() if v == o]
    for x in RELS:
        c = collections.Counter(how(best[(*k, x)]) if (*k, x) in best else 'not run' for k in ks)
        print(f'{NAMES[o]:9} {x:9} ' + '  '.join(f'{c[h]:>17}' for h in ('PROVED by solver', 'REFUTED by search', 'REFUTED by solver', 'UNKNOWN', 'not run')) + f'   of {len(ks)}')
v = lambda k, x: best[(*k, x)]['verdict'] if (*k, x) in best else None
refs = {}
for k, o in RECORDED.items():
    sub, sup, em, un = (v(k, x) for x in ('subset', 'superset', 'empty', 'universal'))
    if o == 'PROVED' and 'REFUTED' in (sub, sup): alarms.append(('proved run with a refuted inclusion', k))
    if o == 'NOT PROVED' and sub == sup == 'PROVED': alarms.append(('refuted run with both inclusions proved', k))
    if em == 'PROVED' and un == 'PROVED': alarms.append(('empty and universal', k))
    if em == 'PROVED' and sub == 'REFUTED': alarms.append(('empty but not a subset', k))
    if un == 'PROVED' and sup == 'REFUTED': alarms.append(('universal but not a superset', k))
    if o == 'PROVED':  # proved runs of one language are equivalent, so empty and universal agree
        for x, y in (('empty', em), ('universal', un)):
            if y in ('PROVED', 'REFUTED') and refs.setdefault((k[:2], x), y) != y: alarms.append(('proved runs of one language differ in ' + x, k))
print('\nempty or universal programs:')
for x in ('empty', 'universal'):
    print(f'  {x}:', [f'{k[1]}.s{k[2]} ({NAMES[o]})' for k, o in RECORDED.items() if v(k, x) == 'PROVED'])
print('\nundecided runs:')
c, words = collections.Counter(), collections.Counter()
for k, o in RECORDED.items():
    if o != 'UNKNOWN': continue
    sub, sup = v(k, 'subset'), v(k, 'superset')
    if 'REFUTED' in (sub, sup):
        q = 'refuted by a word: ' + {('REFUTED', 'REFUTED'): 'both inclusions', ('REFUTED', 'PROVED'): 'subset only, superset proved',
            ('PROVED', 'REFUTED'): 'superset only, subset proved'}.get((sub, sup), 'subset, superset open' if sub == 'REFUTED' else 'superset, subset open')
        n = min(len(best[(*k, x)]['counterexample'].split()) for x in ('subset', 'superset') if v(k, x) == 'REFUTED'); words[n] += 1
        c['TOTAL refuted'] += 1; c['  of these found by search'] += any(best[(*k, x)]['verdict'] == 'REFUTED' and best[(*k, x)]['by'] == 'search' for x in ('subset', 'superset') if (*k, x) in best)
    elif sub == sup == 'PROVED': q = 'proved in both directions'
    elif 'PROVED' in (sub, sup): q = 'one direction proved, other open: ' + ('subset' if sub == 'PROVED' else 'superset')
    else: q = 'open' if sub and sup else 'not run'
    c[q] += 1
for q, n in sorted(c.items()): print(f'  {n:4} {q}')
print('  shortest found word, letters: runs', dict(sorted(words.items())))
print('  still open:', [f'{k[1]}.s{k[2]}: {v(k, "subset")}/{v(k, "superset")}' for k, o in RECORDED.items() if o == 'UNKNOWN' and 'REFUTED' not in (v(k, 'subset'), v(k, 'superset'))])
print('\nchecks by route', dict(collections.Counter(r['route'] for r in map(json.loads, (HERE / 'checks.jsonl').open()))))
print('contradictions:', len(alarms))
for a in alarms[:20]: print('  ', a)
sys.exit(bool(alarms))
