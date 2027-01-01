#!/usr/bin/env python3
"""Re-verify recorded C-RASP programs with the Horn-clause backend.

    python3 benchmarks/learning/verify_chc.py \\
        --sweep benchmarks/learning/results/crasp-round1-20261222 \\
        --out benchmarks/learning/results/crasp-round1-20261222/chc
    python3 benchmarks/learning/verify_chc.py \\
        --synth benchmarks/learning/results/synth-20261222 \\
        --out benchmarks/learning/results/synth-20261222/chc

(The rerun of Table 1; see synth-20261222/COMMANDS.sh and cluster/horn-excl.sbatch.)

Learning: every C-RASP record of --sweep that was verified against a reference.
Synthesis: the final program of every C-RASP run in --synth (programs/ or, for
the rerun.* records, programs-rerun/ next to the run directory). Each program is
checked against its reference with `raspv crasp verify equivalent --route R`
for each route (default eldarica and z3, run one after the other, so each time
is one solver's own). The recorded Kind2 verdict is kept next to them, under
kind2_recorded, so that a rerun of the kind2 route does not overwrite it.
Writes <out>/learned.jsonl and <out>/synth.jsonl; an existing line for the same
program is kept, so an interrupted run resumes. Without --sweep only synth.jsonl
is written; --outcomes UNKNOWN restricts it to the runs whose last check was
undecided (as for the reseed-only ablation, ablation-reseed-20261208/chc).
--literature FILE (records of benchmarks/literature/run_learning.py) adds
<out>/literature.jsonl: every C-RASP program there whose Kind2 check was UNKNOWN,
against benchmarks/literature/programs/crasp/<language>.crasp; with --all-literature,
every C-RASP program there. --known FILE... skips the programs whose (reference,
program content) pair already has a record in one of these files.
"""
import argparse
import hashlib
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
VERDICTS = {0: 'PROVED', 2: 'NOT PROVED', 3: 'UNKNOWN'}


def learned_jobs(sweep):
    files = sorted(sweep.glob('*.jsonl'))
    for line in (l for f in files for l in f.read_text().splitlines() if l.strip()):
        r = json.loads(line)
        v = r.get('verify')
        if r.get('learner') == 'crasp' and isinstance(v, dict) and v.get('reference'):
            yield {'language': r['language'], 'seed': r['seed'], 'reference': v['reference'], 'program': r['program'],
                   'kind2_recorded': v.get('verdict'), 'kind2_recorded_seconds': v.get('seconds')}


def literature_jobs(path, everything=False):
    for r in (json.loads(l) for l in path.read_text().splitlines() if l.strip()):
        if r.get('learner') == 'crasp' and (everything or r.get('verify') == 'UNKNOWN') and r.get('program'):
            yield {'language': r['language'], 'seed': r['seed'], 'program': r['program'],
                   'reference': f"benchmarks/literature/programs/crasp/{r['language']}.crasp",
                   'kind2_recorded': r['verify'], 'kind2_recorded_seconds': r.get('verify_seconds')}


def synth_jobs(synth):
    run_dir = synth.parent if synth.name == 'paper-input' else synth
    for f in sorted(synth.glob('*.crasp*.jsonl')):
        programs = run_dir / ('programs-rerun' if f.name.startswith('rerun.') else 'programs')
        for line in (l for l in f.read_text().splitlines() if l.strip()):
            r = json.loads(line)
            learner = r.get('learner')  # crasp, or crasp-search of run_synthesize.py
            program = programs / f"{r['language']}.{learner}.s{r['seed']}.crasp"
            if learner not in ('crasp', 'crasp-search') or not program.is_file():
                continue
            last = (r.get('log') or [{}])[-1]
            yield {'language': r['language'], 'seed': r['seed'], 'reference': r['reference'],
                   'program': os.path.relpath(program.absolute(), ROOT), 'outcome': r['outcome'],
                   'kind2_recorded': last.get('verify'), 'kind2_recorded_seconds': last.get('verify_seconds')}


def check(job, routes, timeout):
    for route in routes:
        start = time.monotonic()
        done = subprocess.run([sys.executable, str(ROOT / 'cli/rasp.py'), 'crasp', 'verify', 'equivalent',
                               str(ROOT / job['reference']), str(ROOT / job['program']), '--route', route,
                               '--timeout', str(timeout)], capture_output=True, text=True, cwd=ROOT)
        result = {'verdict': VERDICTS.get(done.returncode, 'ERROR'), 'seconds': round(time.monotonic() - start, 2)}
        cex = re.search(r'^counterexample: (.*)$', done.stderr, re.M)
        if cex:
            result['counterexample'] = cex.group(1).replace(' ', '')
        if result['verdict'] == 'ERROR':
            result['error'] = done.stderr.strip()[-300:]
        job[route] = result
    return job


def backfill_recorded(path, jobs):
    """Files written before kind2_recorded existed kept the recorded verdict under
    kind2, which a run of the kind2 route then overwrote. Restore it from the jobs."""
    recorded = {j['program']: j for j in jobs}
    rows = [json.loads(l) for l in path.read_text().splitlines() if l.strip()]
    if all('kind2_recorded' in r for r in rows):
        return
    for r in rows:
        if 'kind2_recorded' not in r:
            job = recorded.get(r['program'], {})
            r['kind2_recorded'] = job.get('kind2_recorded')
            r['kind2_recorded_seconds'] = job.get('kind2_recorded_seconds')
            if not isinstance(r.get('kind2'), dict):
                r.pop('kind2', None)
                r.pop('kind2_seconds', None)
    path.write_text(''.join(json.dumps(r) + '\n' for r in rows))


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument('--sweep', type=Path, help='learning sweep (omit to skip the learned programs)')
    p.add_argument('--synth', type=Path, help='synthesis run directory (omit to skip it)')
    p.add_argument('--literature', type=Path, help='run_learning.py records (Expressivity round 1)')
    p.add_argument('--all-literature', action='store_true',
                   help='with --literature: every C-RASP program, not only those with a Kind2 UNKNOWN')
    p.add_argument('--known', type=Path, nargs='+', default=[],
                   help='records of earlier runs; a (reference, program content) pair recorded there is skipped')
    p.add_argument('--outcomes', nargs='+',
                   help='only synthesis runs with these outcomes, e.g. UNKNOWN (default: all)')
    p.add_argument('--out', type=Path, required=True)
    p.add_argument('--routes', nargs='+', default=['eldarica', 'z3'])
    p.add_argument('--timeout', type=int, default=120)
    p.add_argument('--jobs', type=int, default=2)
    args = p.parse_args(argv)
    args.out.mkdir(parents=True, exist_ok=True)
    synth = [j for j in synth_jobs(args.synth) if not args.outcomes or j['outcome'] in args.outcomes] \
        if args.synth else None
    for name, jobs in (('learned', list(learned_jobs(args.sweep)) if args.sweep else None), ('synth', synth),
                       ('literature', list(literature_jobs(args.literature, args.all_literature))
                        if args.literature else None)):
        if jobs is None:
            continue
        if args.known:
            def pair(j):
                return j['reference'], hashlib.sha1((ROOT / j['program']).read_bytes()).hexdigest()
            known = {pair(r) for f in args.known for r in (json.loads(l) for l in f.read_text().splitlines()
                                                           if l.strip())}
            unique, seen = [], set()
            for j in jobs:
                if pair(j) not in known and pair(j) not in seen:
                    seen.add(pair(j))
                    unique.append(j)
            print(f'{name}: {len(jobs) - len(unique)} programs already checked as the same pair', file=sys.stderr)
            jobs = unique
        path = args.out / f'{name}.jsonl'
        if path.exists():
            backfill_recorded(path, jobs)
        done = {json.loads(l)['program'] for l in path.read_text().splitlines() if l.strip()} if path.exists() else set()
        todo = [j for j in jobs if j['program'] not in done]
        print(f'{name}: {len(todo)} to check, {len(done)} already done', file=sys.stderr)
        with path.open('a') as out, ThreadPoolExecutor(args.jobs) as pool:
            for r in pool.map(lambda j: check(j, args.routes, args.timeout), todo):
                out.write(json.dumps(r) + '\n')
                out.flush()
                print(f"{name} {r['language']} s{r['seed']}: recorded kind2 {r['kind2_recorded']}, "
                      + ', '.join(f"{x} {r[x]['verdict']} ({r[x]['seconds']}s)" for x in args.routes), file=sys.stderr)
    return 0


if __name__ == '__main__':
    sys.exit(main())
