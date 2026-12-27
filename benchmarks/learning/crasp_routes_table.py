#!/usr/bin/env python3
"""Numbers for the C-RASP routes table of the 10-page paper (tab:crasp-routes).

Reads the Horn-clause checks of the rerun of 2026-12-22 (every route with 120 s): the round-1
programs of the FLaRe and Classic C-RASP runs (results/crasp-round1-20261222/chc/learned.jsonl)
and the final programs of synthesis on all four sets (results/synth-20261222/chc/synth.jsonl),
keeps one check per distinct (reference, program text) pair, and prints per route: proved,
refuted, unknown and the median time over decided checks.  The race row is the faster decided
answer of Eldarica and Z3 Spacer, computed from their separate runs (what `--route chc` does in
one run).  With --all-sets it also reads the round-1 programs of Expressivity and Subregular
(benchmarks/literature/results/learning-20261222/chc-all).  Until 2026-12-22 it read
results/chc-20261209, synth-2026121{8,20}/chc and literature learning-2026121{8,20}/chc-all.
"""
import hashlib, json, os, statistics, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
SOURCES = [os.path.join(HERE, 'results', 'crasp-round1-20261222', 'chc', 'learned.jsonl'),
           os.path.join(HERE, 'results', 'synth-20261222', 'chc', 'synth.jsonl')]
MORE = [os.path.join(ROOT, 'benchmarks', 'literature', 'results', 'learning-20261222', 'chc-all', 'literature.jsonl')]
DEC = ('PROVED', 'NOT PROVED')
ROUTES = [('Lustre', 'Kind2', ['kind2']), ('Horn', 'Kind2', ['kind2-ts']),
          ('Horn', 'Eldarica', ['eldarica']), ('Horn', 'Spacer', ['z3']),
          ('Horn', 'Eldarica || Spacer', ['eldarica', 'z3'])]


def digest(path):
    with open(os.path.join(ROOT, path), 'rb') as f:
        return hashlib.sha1(f.read()).hexdigest()


def main():
    rows, seen = [], set()
    for path in SOURCES + (MORE if '--all-sets' in sys.argv[1:] else []):
        with open(path) as f:
            for line in f:
                r = json.loads(line)
                key = (r['reference'], digest(r['program']))
                if key not in seen:
                    seen.add(key)
                    rows.append(r)
    print(f'{len(rows)} distinct checks')
    for enc, solver, keys in ROUTES:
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
        print(f'{enc:6s} {solver:20s} proved {proved:3d} refuted {refuted:3d} '
              f'unknown {unknown:3d} median {statistics.median(times):.2f} s')


if __name__ == '__main__':
    sys.exit(main())
