#!/usr/bin/env python3
"""rasp synthesize on the 75 languages (known) and on benchmarks/random_languages (new), two runs at a time; a finished run is not repeated.
  RASPV_CHECKOUT=... run.py OUT known|new bottom-up|growing SEED DIALECT...
RASPV_CHECKOUT is a built copy of this repository with the git-ignored data. The protocol of ../learn-seeds1-5-20261230: 300 training words, 10 rounds, 20 minutes per run, 120 s per check."""
import concurrent.futures as cf, json, os, subprocess, sys, time
from pathlib import Path
ROOT = Path(os.environ['RASPV_CHECKOUT'])
OUT, which, learner, seed, dialects = Path(sys.argv[1]).resolve(), sys.argv[2], sys.argv[3], sys.argv[4], sys.argv[5:]
if which == 'known':
    langs = sorted({tuple(l.split()[:2]) for l in (ROOT / 'benchmarks/drasp/results/synth-drasp-search-all-20261230/JOBS').read_text().splitlines()})
else:
    langs = [('new', n) for n in json.loads((ROOT / 'benchmarks/random_languages/data/manifest.json').read_text())['languages']]
def one(set_, lang, dialect):
    out = OUT / 'runs' / f'{set_}.{dialect}.{lang}.s{seed}.jsonl'
    if out.exists() and out.read_text().endswith('}\n'): return
    out.parent.mkdir(parents=True, exist_ok=True); out.unlink(missing_ok=True)
    where = {'classic': ['--data', 'benchmarks/learning/classic'], 'flare': ['--data', 'benchmarks/learning/flare'],
             'new': ['--data', 'benchmarks/random_languages/data', '--references', 'benchmarks/random_languages/references']}.get(
             set_, ['--data', 'benchmarks/literature/data', '--references', 'benchmarks/literature/programs'])
    subprocess.run(['nice', '-n', '10', sys.executable, 'benchmarks/learning/run_synthesize.py', *where, '--languages', lang, '--learners', dialect,
                    '--seeds', seed, '--rounds', '10', '--timeout', '1200', '--verify-timeout', '120', '--variant-max-length', '12',
                    '--variant-learner', learner, '--results', str(out), '--programs', str(OUT / 'programs')], cwd=ROOT, stdout=subprocess.DEVNULL)
    r = json.loads(out.read_text())
    print(time.strftime('%H:%M:%S'), set_, dialect, lang, f's{seed}', r['outcome'], f"rounds={r['rounds']}", f"{r['seconds']}s", flush=True)
jobs = [(s, l, d) for d in dialects for s, l in langs]
print(time.strftime('%H:%M:%S'), 'start', which, learner, len(jobs), flush=True)
with cf.ThreadPoolExecutor(2) as pool: list(pool.map(lambda j: one(*j), jobs))
print(time.strftime('%H:%M:%S'), 'done', flush=True)
