#!/usr/bin/env python3
"""D-RASP synthesis with the bottom-up learner (drasp synthesize --learner bottom-up --search).

Protocol of ../synth-drasp-shortwords-20261230 (setting `search`): 300 training words, up to 10 rounds, 20 minutes per
run, 120 s per check, 100,000 letters of short words per candidate, D-RASP references. One file per run; a finished run
is not repeated.

  python3 run.py [-j 2] classic            12 Classic languages, seeds 1-5
  python3 run.py [-j 2] others [--seeds 1] the 63 other languages, seed 1 unless other seeds are given
"""
import argparse, concurrent.futures as cf, json, subprocess, sys, time
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
JOBS = [l.split() for l in (HERE.parent / 'synth-drasp-search-all-20261230/JOBS').read_text().splitlines()]


def one(set_, lang, seed):
    out = HERE / 'runs' / f'{set_}.{lang}.s{seed}.jsonl'
    if out.exists() and out.read_text().endswith('}\n'):
        return
    out.parent.mkdir(exist_ok=True)
    out.unlink(missing_ok=True)
    data = {'classic': 'benchmarks/learning/classic', 'flare': 'benchmarks/learning/flare'}.get(set_)
    where = ['--data', data] if data else ['--data', 'benchmarks/literature/data', '--references', 'benchmarks/literature/programs']
    subprocess.run(['nice', '-n', '10', sys.executable, 'benchmarks/learning/run_synthesize.py', *where,
                    '--drasp-references', f'benchmarks/drasp/references/{set_}', '--languages', lang, '--learners', 'drasp',
                    '--seeds', seed, '--rounds', '10', '--timeout', '1200', '--verify-timeout', '120', '--drasp-search',
                    '--drasp-learner', 'bottom-up', '--results', str(out), '--programs', str(HERE / 'programs')],
                   cwd=ROOT, stdout=subprocess.DEVNULL)
    r = json.loads(out.read_text())
    print(time.strftime('%H:%M:%S'), set_, lang, f's{seed}', r['outcome'], f"rounds={r['rounds']}", f"{r['seconds']}s", flush=True)


p = argparse.ArgumentParser()
p.add_argument('what', choices=['classic', 'others'])
p.add_argument('-j', type=int, default=2)
p.add_argument('--seeds', nargs='+', default=['1'])
a = p.parse_args()
jobs = [j for j in JOBS if (j[0] == 'classic') == (a.what == 'classic') and (a.what == 'classic' or j[2] in a.seeds)]
jobs.sort(key=lambda j: j[2])
print(time.strftime('%H:%M:%S'), 'start', a.what, len(jobs), flush=True)
with cf.ThreadPoolExecutor(a.j) as pool:
    list(pool.map(lambda j: one(*j), jobs))
print(time.strftime('%H:%M:%S'), 'done', flush=True)
