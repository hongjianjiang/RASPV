#!/usr/bin/env python3
"""The C-RASP routes with and without the mined affine invariants (results/lemma-ablation-20261224).

    python3 benchmarks/learning/lemma_ablation.py

Families: results/lemma-ablation-20261224/families/{lemmas,nolemmas}/<family>.<route>/results.jsonl
(crasp_families.py, 300 s, one process per family, route and arm). A family instance counts as decided
when its verdict is correct (a refutation needs a counterexample within the limit, as in
crasp_families.py); the race of Eldarica and Spacer decides what either decides.
Synthesis checks: the 639 distinct checks of crasp_routes_table.py --all-sets, with the invariants
(the chc/ and chc-all/ folders of the rerun of 2026-12-22) and without them (chc-nolemmas/ and
chc-all-nolemmas/, RASPV_CHC_LEMMAS=0), 120 s per check.  Prints decided instances per route and arm, and
for the checks proved, refuted, undecided and the median time of decided checks.
"""
import hashlib, json, os, statistics, sys
from collections import defaultdict
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
OUT = HERE / 'results' / 'lemma-ablation-20261224'
LIT = ROOT / 'benchmarks' / 'literature' / 'results' / 'learning-20261222'
ARMS = {'lemmas': [HERE / 'results/crasp-round1-20261222/chc/learned.jsonl',
                   HERE / 'results/synth-20261222/chc/synth.jsonl', LIT / 'chc-all/literature.jsonl'],
        'nolemmas': [HERE / 'results/crasp-round1-20261222/chc-nolemmas/learned.jsonl',
                     HERE / 'results/synth-20261222/chc-nolemmas/synth.jsonl', LIT / 'chc-all-nolemmas/literature.jsonl']}
ROUTES = [('Lustre', 'Kind2', ['kind2']), ('Horn', 'Kind2', ['kind2-ts']), ('Horn', 'Eldarica', ['eldarica']),
          ('Horn', 'Spacer', ['z3']), ('Horn', 'Eldarica || Spacer', ['eldarica', 'z3'])]
DEC = ('PROVED', 'NOT PROVED')


def families():
    """{arm: {route: {(family, k): record}}}"""
    out = defaultdict(lambda: defaultdict(dict))
    for arm in ('lemmas', 'nolemmas'):
        for f in sorted((OUT / 'families' / arm).glob('*/results.jsonl')):
            for r in map(json.loads, f.read_text().splitlines()):
                out[arm][r['route']][(r['family'], r['k'])] = r
    return out


def digest(path):
    return hashlib.sha1((ROOT / path).read_bytes()).hexdigest()


def checks(arm):
    rows, seen = {}, set()
    for path in ARMS['lemmas']:  # the population: one record per distinct (reference, program text)
        for r in map(json.loads, path.read_text().splitlines()):
            key = (r['reference'], digest(r['program']))
            if key not in seen:
                seen.add(key)
                rows[key] = r
    if arm == 'nolemmas':
        other = {}
        for path in ARMS['nolemmas']:
            if path.exists():
                for r in map(json.loads, path.read_text().splitlines()):
                    other.setdefault((r['reference'], digest(r['program'])), r)
        rows = {k: {**{x: v for x, v in r.items() if x == 'kind2'}, **other[k]} for k, r in rows.items() if k in other}
    return list(rows.values())


def main():
    fam = families()
    print('Families (decided of 132):')
    for enc, solver, keys in ROUTES:
        line = f'  {enc:6s} {solver:20s}'
        for arm in ('lemmas', 'nolemmas'):
            if all(k in fam[arm] for k in keys):
                inst = set().union(*(fam[arm][k] for k in keys))
                n = sum(any(fam[arm][k].get(i, {}).get('correct') for k in keys) for i in inst)
                line += f'  {arm} {n:3d}'
        print(line)
    for arm in ('lemmas', 'nolemmas'):
        rows = checks(arm)
        print(f'Synthesis checks, {arm}: {len(rows)} distinct')
        for enc, solver, keys in ROUTES:
            if not all(k in rows[0] for k in keys):
                continue
            proved = refuted = unknown = 0
            times = []
            for r in rows:
                dec = [r[k] for k in keys if r[k]['verdict'] in DEC]
                if not dec:
                    unknown += 1
                    continue
                best = min(dec, key=lambda v: v['seconds'])
                proved += best['verdict'] == 'PROVED'
                refuted += best['verdict'] == 'NOT PROVED'
                times.append(best['seconds'])
            print(f'  {enc:6s} {solver:20s} proved {proved:3d} refuted {refuted:3d} unknown {unknown:3d} '
                  f'median {statistics.median(times):.2f} s')


if __name__ == '__main__':
    sys.exit(main())
