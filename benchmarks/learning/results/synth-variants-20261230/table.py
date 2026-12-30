#!/usr/bin/env python3
"""The records of seed 1 (or of the folder given) next to the C-RASP runs of ../synth-20261222 with the same seeds."""
import collections
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
folder = HERE / (sys.argv[1] if len(sys.argv) > 1 else 'seed1')
NAMES = ['crasp', 'rasp', 'rasp-l', 's-rasp']
SHORT = {'PROVED': 'proved', 'NOT PROVED': 'refuted', 'UNKNOWN': 'unknown'}
runs, seeds = collections.defaultdict(list), set()
for f in sorted(folder.glob('*.jsonl')):
    suite, learner, language = f.name[:-6].split('.')
    for r in map(json.loads, f.open()):
        runs[suite, language, learner].append(r)
        seeds.add(r['seed'])
for suite, language in {k[:2] for k in runs}:
    old = HERE.parent / 'synth-20261222' / f'{suite}.crasp.{language}.jsonl'
    runs[suite, language, 'crasp'] = [r for r in map(json.loads, old.open()) if r['seed'] in seeds]


def cell(r):
    log = r['log']
    outcome = SHORT.get(r['outcome'], r['outcome'].lower())
    bound = [x['no_difference_up_to'] for x in log if 'no_difference_up_to' in x]
    if outcome == 'unknown' and bound:
        outcome += f' (≤{bound[0]})'
    fit = '' if all(x['learn'] == 'fits' for x in log) else ', not all fit'
    first = SHORT.get(log[0].get('verify'), '?') if log else '-'
    return f"{outcome}, {len(log)} r, first {first}, {r['seconds']:.0f} s{fit}"


for suite in ('classic', 'flare', 'expressivity', 'subregular'):
    languages = sorted({k[1] for k in runs if k[0] == suite})
    if not languages:
        continue
    print(f'\n## {suite}\n\n| language | ' + ' | '.join(NAMES) + ' |\n|' + '---|' * 5)
    for l in languages:
        print(f'| {l} | ' + ' | '.join('; '.join(map(cell, runs[suite, l, n])) or '-' for n in NAMES) + ' |')
    print()
    for n in NAMES:
        rs = [r for l in languages for r in runs[suite, l, n]]
        c = collections.Counter(SHORT.get(r['outcome'], r['outcome']) for r in rs)
        t = sorted(r['seconds'] for r in rs)
        one = sum(r['outcome'] == 'PROVED' and len(r['log']) == 1 for r in rs)
        if t:
            print(f"- {n}: {len(rs)} runs, {dict(c)}, {one} proved in round 1, median {t[len(t)//2]:.1f} s, total {sum(t)/60:.1f} min")
