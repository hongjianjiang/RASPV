#!/usr/bin/env python3
"""Numbers for the C-RASP routes table of the 10-page paper (tab:crasp-routes).

Reads results/chc-20261209/{learned,synth}.jsonl (the round-1 and final programs of the
65 FLaRe and Classic C-RASP runs, every route with 120 s), keeps one check per distinct
(reference, program text) pair, and prints per route: proved, refuted, unknown and the
median time over decided checks.  The race row is the faster decided answer of Eldarica
and Z3 Spacer, computed from their separate runs (what `--route chc` does in one run).
With --all-sets it also reads the final programs of synthesis on Expressivity and
Subregular (results/synth-20261218/chc, results/synth-20261220/chc) and their round-1
programs (benchmarks/literature/results/learning-2026121{8,20}/chc-all), every route with 120 s.
"""
import hashlib, json, os, statistics, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
RES = os.path.join(HERE, 'results', 'chc-20261209')
SOURCES = [os.path.join(RES, 'learned.jsonl'), os.path.join(RES, 'synth.jsonl')]
MORE = [os.path.join(HERE, 'results', 'synth-20261218', 'chc', 'synth.jsonl'),
        os.path.join(HERE, 'results', 'synth-20261220', 'chc', 'synth.jsonl'),
        os.path.join(ROOT, 'benchmarks', 'literature', 'results', 'learning-20261218', 'chc-all', 'literature.jsonl'),
        os.path.join(ROOT, 'benchmarks', 'literature', 'results', 'learning-20261220', 'chc-all', 'literature.jsonl')]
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
