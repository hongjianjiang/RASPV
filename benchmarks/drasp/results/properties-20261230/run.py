#!/usr/bin/env python3
"""empty(P), universal(P), subset(P, L) and subset(L, P) for the final programs P of the D-RASP synthesis runs
(learning/results/synth-drasp-only-20261229) and their D-RASP references L. Appends one JSON line per check to
checks.jsonl; finished checks are skipped. Run from the root of the repository, after ./raspv has been built:
  python3 run.py --route chc --timeout 60 -j 3 [--sets classic] [--outcomes UNKNOWN] [--relations ...]
                 [--open]     only the checks that no earlier route decided
                 [--until 15:55]  start no check after this local time"""
import argparse, glob, json, os, re, subprocess, threading, time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
HERE = Path(__file__).resolve().parent
RUNS = Path('benchmarks/learning/results/synth-drasp-only-20261229')
RELATIONS = ['empty', 'universal', 'subset', 'superset']  # subset: L(P) in L; superset: L in L(P), the files swapped
p = argparse.ArgumentParser()
p.add_argument('--route', default='chc'); p.add_argument('--timeout', type=int, default=60); p.add_argument('-j', type=int, default=3)
p.add_argument('--sets', nargs='+'); p.add_argument('--outcomes', nargs='+'); p.add_argument('--relations', nargs='+', default=RELATIONS)
p.add_argument('--open', action='store_true'); p.add_argument('--until')
a = p.parse_args()
OUT = HERE / 'checks.jsonl'
done = [json.loads(l) for l in OUT.open()] if OUT.exists() else []
key = lambda r: (r['set'], r['language'], r['seed'], r['relation'])
tried = {(*key(r), r['route']) for r in done}
decided = {key(r) for r in done if r['verdict'] in ('PROVED', 'REFUTED')}
jobs = []
for f in sorted(RUNS.glob('*.jsonl')):
    s, _, language = f.name[:-6].split('.')
    for r in map(json.loads, f.open()):
        for relation in a.relations:
            k = dict(set=s, language=language, seed=r['seed'], relation=relation)
            if (a.sets and s not in a.sets) or (a.outcomes and r['outcome'] not in a.outcomes) or (*key(k), a.route) in tried \
                    or (a.open and key(k) in decided): continue
            jobs.append({**k, 'recorded': r['outcome'], 'program': str(RUNS / 'programs' / f"{language}.drasp.s{r['seed']}.json"),
                         'reference': r['reference']})
lock, n = threading.Lock(), 0
def go(j):
    global n
    if a.until and time.strftime('%H:%M') >= a.until: return
    P, L = j['program'], j['reference']
    files = {'subset': ['subset', P, L], 'superset': ['subset', L, P]}.get(j['relation'], [j['relation'], P])
    t = time.time()
    r = subprocess.run(['./raspv', 'drasp', 'verify', *files, '--route', a.route, '--timeout', str(a.timeout)],
                       capture_output=True, text=True)
    text = r.stdout + r.stderr
    verdict = {0: 'PROVED', 2: 'REFUTED', 3: 'UNKNOWN'}.get(r.returncode, 'ERROR')
    if verdict != 'ERROR' and r.stdout.split()[-1:] != [verdict]: verdict = 'ERROR'
    word = re.search(r'^counterexample: (.*)$', text, re.M); solver = re.search(r'^solver: (.*)$', text, re.M)
    said = re.search(r'^on it, (.*)$', text, re.M)
    rec = {**j, 'route': a.route, 'timeout': a.timeout, 'verdict': verdict, 'by': solver[1] if solver else a.route,
           'counterexample': word and word[1], 'interpreter': said and said[1], 'seconds': round(time.time() - t, 2)}
    if verdict == 'ERROR': rec['output'] = text[-500:]
    with lock:
        with OUT.open('a') as f: f.write(json.dumps(rec) + '\n')
        n += 1
        if n % 100 == 0: print(f"{time.strftime('%H:%M:%S')} {n} of {len(jobs)}", flush=True)
print(time.strftime('%H:%M:%S'), len(jobs), 'checks', flush=True)
with ThreadPoolExecutor(a.j) as e: list(e.map(go, jobs))
print(time.strftime('%H:%M:%S'), 'done', n, flush=True)
