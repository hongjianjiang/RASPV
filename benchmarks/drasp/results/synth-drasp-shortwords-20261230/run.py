#!/usr/bin/env python3
"""D-RASP synthesis with and without the short-word search, on the same machine.

Both settings use the protocol of benchmarks/learning/results/synth-drasp-only-20261229 (300 training words, up to 10
rounds, 20,000 iterations x 5 restarts, 20 minutes per run, 120 s per check, D-RASP references); `search` adds
`drasp synthesize --search` (100,000 letters read per candidate). One file per run; a finished run is not repeated.

  python3 run.py [-j 2] [--stage 1|2] [--until HH:MM]
"""
import argparse, concurrent.futures as cf, json, subprocess, sys, time
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
OPEN = 'a-before-b anbn anbncn contains-ab dyck-1 tomita-2 tomita-4 tomita-7'.split()  # not all 5 runs proved in the record
REST = 'a-star-b-star aa-star count-eq tomita-1'.split()
STAGE1 = [(l, s) for s in (1, 2) for l in OPEN]
STAGE2 = [(l, s) for s in (3, 4, 5) for l in OPEN] + [(l, s) for s in range(1, 6) for l in REST]


def one(setting, lang, seed, until):
    out = HERE / setting / f'{lang}.s{seed}.jsonl'
    if out.exists() and out.read_text().endswith('}\n'):
        return
    if until and time.strftime('%H:%M') >= until:
        return
    out.parent.mkdir(exist_ok=True)
    out.unlink(missing_ok=True)
    cmd = ['nice', '-n', '10', sys.executable, 'benchmarks/learning/run_synthesize.py', '--data', 'benchmarks/learning/classic',
           '--drasp-references', 'benchmarks/drasp/references/classic', '--languages', lang, '--learners', 'drasp',
           '--seeds', str(seed), '--rounds', '10', '--timeout', '1200', '--verify-timeout', '120',
           '--results', str(out), '--programs', str(HERE / setting / 'programs')]
    subprocess.run(cmd + (['--drasp-search'] if setting == 'search' else []), cwd=ROOT, stdout=subprocess.DEVNULL)
    r = json.loads(out.read_text())
    last = r['log'][-1]['verify'] if r['log'] else None
    print(time.strftime('%H:%M:%S'), setting, lang, f's{seed}', r['outcome'], f'last={last}', f"rounds={r['rounds']}",
          f"{r['seconds']}s", flush=True)


p = argparse.ArgumentParser()
p.add_argument('-j', type=int, default=2)
p.add_argument('--stage', type=int, default=1)
p.add_argument('--until')
a = p.parse_args()
print(time.strftime('%H:%M:%S'), 'start, stage', a.stage, flush=True)
with cf.ThreadPoolExecutor(a.j) as pool:  # the two settings of a run are neighbours, under the same load
    list(pool.map(lambda t: one(*t, a.until), [(m, l, s) for l, s in (STAGE1 if a.stage == 1 else STAGE2) for m in ('old', 'search')]))
print(time.strftime('%H:%M:%S'), 'done', flush=True)
