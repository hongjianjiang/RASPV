#!/usr/bin/env python3
"""D-RASP synthesis: the learners on the 75 languages (known) and on ../../random_languages (new).

  run.py OUT known|new LEARNER ROUNDS SEED...   two runs at a time; a finished run is not repeated
300 training words, 20 minutes per run, 120 s per check, D-RASP references, the short-word search.
RASPV_CHECKOUT: the repository; MORE_WORDS=N: --drasp-more-words N; ONLY="LANG ...": only these languages."""
import concurrent.futures as cf, json, os, subprocess, sys, time
from pathlib import Path
ROOT = Path(os.environ['RASPV_CHECKOUT'])
OUT, which, learner, rounds, seeds = Path(sys.argv[1]).resolve(), sys.argv[2], sys.argv[3], sys.argv[4], sys.argv[5:]
if which == 'known':
    J = ROOT / 'benchmarks/drasp/results/synth-drasp-search-all-20261230/JOBS'
    langs = sorted({tuple(l.split()[:2]) for l in J.read_text().splitlines()})
else:
    langs = [('new', n) for n in json.loads((ROOT / 'benchmarks/random_languages/data/manifest.json').read_text())['languages']]
def one(set_, lang, seed):
    out = OUT / 'runs' / f'{set_}.{lang}.s{seed}.jsonl'
    if out.exists() and out.read_text().endswith('}\n'): return
    out.parent.mkdir(parents=True, exist_ok=True); out.unlink(missing_ok=True)
    where = {'classic': ['--data', 'benchmarks/learning/classic'], 'flare': ['--data', 'benchmarks/learning/flare'],
             'new': ['--data', 'benchmarks/random_languages/data']}.get(set_, ['--data', 'benchmarks/literature/data', '--references', 'benchmarks/literature/programs'])
    refs = 'benchmarks/random_languages/references/drasp' if set_ == 'new' else f'benchmarks/drasp/references/{set_}'
    subprocess.run(['nice', '-n', '10', sys.executable, 'benchmarks/learning/run_synthesize.py', *where, '--drasp-references', refs,
                    '--languages', lang, '--learners', 'drasp', '--seeds', seed, '--rounds', rounds, '--timeout', '1200', '--verify-timeout', '120',
                    '--drasp-search', '--drasp-learner', learner, '--results', str(out), '--programs', str(OUT / 'programs')] + (['--drasp-more-words', os.environ['MORE_WORDS']] if 'MORE_WORDS' in os.environ else []), cwd=ROOT, stdout=subprocess.DEVNULL)
    r = json.loads(out.read_text())
    print(time.strftime('%H:%M:%S'), set_, lang, f's{seed}', r['outcome'], f"rounds={r['rounds']}", f"{r['seconds']}s", flush=True)
if 'ONLY' in os.environ: langs = [x for x in langs if x[1] in os.environ['ONLY'].split()]
jobs = [(s, l, x) for x in seeds for s, l in langs]
print(time.strftime('%H:%M:%S'), 'start', which, learner, len(jobs), flush=True)
with cf.ThreadPoolExecutor(2) as pool: list(pool.map(lambda j: one(*j), jobs))
print(time.strftime('%H:%M:%S'), 'done', flush=True)
