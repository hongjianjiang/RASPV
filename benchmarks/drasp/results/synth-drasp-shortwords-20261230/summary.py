#!/usr/bin/env python3
"""Compares the settings old and search on the runs that both have finished; --held-out runs the proved programs on the
test and validation words of benchmarks/learning/classic (labels from its generator, not used for learning)."""
import collections, json, statistics, subprocess, sys, tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
runs = {m: {} for m in ('old', 'search')}
for m in runs:
    for f in sorted((HERE / m).glob('*.jsonl')):
        if f.read_text().endswith('}\n'):
            r = json.loads(f.read_text())
            runs[m][r['language'], r['seed']] = r
record = {}
for f in (ROOT / 'benchmarks/learning/results/synth-drasp-only-20261229').glob('classic.*.jsonl'):
    for l in f.read_text().splitlines():
        r = json.loads(l)
        record[r['language'], r['seed']] = r
both = sorted(set(runs['old']) & set(runs['search']))


def last(r):  # the verdict on the last candidate, not that of the run
    return {'NOT PROVED': 'REFUTED'}.get(r['log'][-1]['verify'], r['log'][-1]['verify']) if r['log'] else 'none'


print(len(both), 'runs in both settings')
for m, R in (('record', record), *runs.items()):
    rs = [R[k] for k in both]
    log = [x for r in rs for x in r['log']]
    route = collections.Counter(x.get('verify_route', 'kind2') for x in log if 'counterexample' in x)
    print(f'{m:7} last candidate {dict(collections.Counter(map(last, rs)))}; outcome '
          f"{dict(collections.Counter(r['outcome'] for r in rs))}; counterexamples {dict(route)}; rounds {len(log)}, of these "
          f"UNKNOWN {sum(x['verify'] == 'UNKNOWN' for x in log)}, not fitting {sum(x['learn'] != 'fits' for x in log)}; "
          f"hours {sum(r['seconds'] for r in rs) / 3600:.2f}, median s {statistics.median(r['seconds'] for r in rs):.0f}; "
          f"learn h {sum(x['learn_seconds'] for x in log) / 3600:.2f}, verify h {sum(x['verify_seconds'] for x in log) / 3600:.2f}; "
          f"languages proved {len({k[0] for k in both if last(R[k]) == 'PROVED'})}")
for k in both:
    print(f"  {k[0]:14} s{k[1]}  " + '  |  '.join(f"{m} {last(R[k]):8} {R[k]['rounds']:2} rounds {R[k]['seconds']:5.0f} s"
                                                 for m, R in (('record', record), *runs.items())))
if '--held-out' in sys.argv:
    with tempfile.TemporaryDirectory() as tmp:
        lines = []
        for m, R in runs.items():
            for (l, s), r in R.items():
                if last(r) == 'PROVED':
                    p = json.loads((HERE / m / 'programs' / f'{l}.drasp.s{s}.json').read_text())
                    if 'positions' in p:  # words longer than the samples
                        p['positions'] = max(p['positions'], 1000)
                    q = Path(tmp) / f'{m}.{l}.s{s}.json'
                    q.write_text(json.dumps(p))
                    lines += [f'{q} benchmarks/learning/classic/{l}/{w}.csv' for w in ('test', 'validation-short', 'validation-long')]
        out = subprocess.run(['java', '-cp', 'cli/target/scala-3.7.3/raspv.jar', str(HERE / 'HeldOut.java')], cwd=ROOT,
                             input='\n'.join(lines), text=True, capture_output=True, check=True).stdout.split('\n')
        rows = [l.split() for l in out if l]
        assert len(rows) == len(lines)
        print(f"held out: {len(rows) // 3} proved programs, {sum(int(r[2]) for r in rows)} words, wrong {sum(int(r[3]) for r in rows)}")
        for r in rows:
            if r[3] != '0':
                print('  WRONG', Path(r[0]).name, r[1], r[3])
