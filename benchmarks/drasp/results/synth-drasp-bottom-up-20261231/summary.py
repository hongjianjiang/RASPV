#!/usr/bin/env python3
"""The bottom-up learner for D-RASP (runs/) against the two-layer learner, both with --search, on the same languages and seeds:
Classic, seeds 1-5, against ../synth-drasp-shortwords-20261230/search (same Mac) and the other 63 languages, seed 1, against
../synth-drasp-search-all-20261230 (cluster, so only the verdicts compare). Verdicts as the loop ends, without Eldarica and Z3.
--held-out runs every proved program on the words that are not in the 300 training words."""
import collections, json, statistics, subprocess, sys, tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
ALL = HERE.parent / 'synth-drasp-search-all-20261230'
bench = {l.split()[1]: l.split()[0] for l in (ALL / 'JOBS').read_text().splitlines()}
load = lambda fs: {(r['language'], r['seed']): r for f in fs if f.read_text().endswith('}\n') for r in map(json.loads, f.read_text().splitlines())}
new = load((HERE / 'runs').glob('*.jsonl'))
mac = load((HERE.parent / 'synth-drasp-shortwords-20261230/search').glob('*.jsonl'))
cluster = load((ALL / 'runs').glob('*.jsonl'))


def verdict(r):
    return {'PROVED': 'proved', 'NOT PROVED': 'refuted', 'UNKNOWN': 'undecided'}.get(r['outcome'], r['outcome'])


def line(name, R, ks):
    rs = [R[k] for k in ks]
    log = [x for r in rs for x in r['log']]
    c = collections.Counter(map(verdict, rs))
    lang = collections.Counter(k[0] for k in ks if verdict(R[k]) == 'proved')
    print(f"  {name:10} {dict(c)}; languages {len(lang)}, every seed {sum(n == len([k for k in ks if k[0] == l]) for l, n in lang.items())}; "
          f"rounds {len(log)}, not fitting {sum(x['learn'] != 'fits' for x in log)}; minutes {sum(r['seconds'] for r in rs) / 60:.1f} (learn "
          f"{sum(x['learn_seconds'] for x in log) / 60:.1f}, verify {sum(x['verify_seconds'] for x in log) / 60:.1f}), median s "
          f"{statistics.median(r['seconds'] for r in rs):.0f}, longest {max(r['seconds'] for r in rs):.0f}")
    ops = [len(json.loads(p.read_text())['ops']) for k in ks if verdict(R[k]) == 'proved' for p in [program(name, k)] if p.exists()]
    lay = collections.Counter(R[k]['log'][-1].get('layers') for k in ks if verdict(R[k]) == 'proved')
    print(f"             proved programs: operations median {statistics.median(ops) if ops else '-'}, max {max(ops, default='-')}; attention layers {dict(sorted(lay.items(), key=str))}")


def program(name, k):
    d = {'bottom-up': HERE, 'two-layer': ALL if bench[k[0]] != 'classic' else HERE.parent / 'synth-drasp-shortwords-20261230/search'}[name]
    return d / 'programs' / f'{k[0]}.drasp.s{k[1]}.json'


groups = ['classic', 'flare', 'expressivity', 'subregular', 'not classic']
for g in groups:
    old = mac if g == 'classic' else cluster
    ks = sorted(k for k in new if (bench[k[0]] == g or g == 'not classic' != bench[k[0]] and bench[k[0]] != 'classic') and k in old)
    if not ks:
        continue
    print(g, len(ks), 'runs,', len({k[0] for k in ks}), 'languages')
    line('two-layer', old, ks)
    line('bottom-up', new, ks)
    P = lambda R: {k for k in ks if verdict(R[k]) == 'proved'}
    f = lambda s: ' '.join(f'{l}.s{i}' for l, i in sorted(s))
    if g in ('classic', 'not classic'):
        print('  proved only by bottom-up:', len(P(new) - P(old)), f(P(new) - P(old)))
        print('  proved only by two-layer:', len(P(old) - P(new)), f(P(old) - P(new)))
        print('  bottom-up not proved:', ' '.join(f'{l}.s{i}:{verdict(new[l, i])}' for l, i in ks if verdict(new[l, i]) != 'proved'))
never = {l for l in bench if not any(verdict(r) == 'proved' for (m, _), r in cluster.items() if m == l)}
print('never proved by the two-layer learner in five cluster runs, as the loop ends:', len(never), '; now proved:',
      sorted({l for (l, s), r in new.items() if l in never and verdict(r) == 'proved'}))
if '--held-out' in sys.argv:
    with tempfile.TemporaryDirectory() as tmp:
        lines = []
        for (l, s), r in sorted(new.items()):
            if verdict(r) != 'proved':
                continue
            d = ROOT / ('benchmarks/learning/' + bench[l] if bench[l] in ('classic', 'flare') else 'benchmarks/literature/data') / l
            train = set([x for x in (d / 'train.csv').read_text().splitlines() if x.strip() and x.strip() not in ('+,', '-,')][:300])
            w = Path(tmp) / f'{l}.csv'
            w.write_text('\n'.join(sorted({x for f in d.glob('*.csv') if f.name != 'train.csv' for x in f.read_text().splitlines()} - train)) + '\n')
            p = json.loads(program('bottom-up', (l, s)).read_text())
            p['positions'] = max(p['positions'], 1000)
            q = Path(tmp) / f'{l}.s{s}.json'
            q.write_text(json.dumps(p))
            lines.append(f'{q} {w}')
        jobs = [subprocess.Popen(['nice', '-n', '10', 'java', '-Xss64m', '-cp', 'cli/target/scala-3.7.3/raspv.jar', str(ALL / 'HeldOut.java')],
                                 cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True) for _ in range(4)]
        import threading
        rows = []
        def feed(i):
            rows.extend(x.split() for x in jobs[i].communicate('\n'.join(lines[i::4]))[0].splitlines())
        ts = [threading.Thread(target=feed, args=(i,)) for i in range(4)]
        [t.start() for t in ts]; [t.join() for t in ts]
        assert len(rows) == len(lines), (len(rows), len(lines))
        print(f"held out: {len(rows)} proved programs, {sum(int(r[2]) for r in rows)} checks, fewest words {min(int(r[2]) for r in rows)}, "
              f"programs with a wrong word {[(Path(r[0]).name, r[3]) for r in rows if r[3] != '0']}")
