#!/usr/bin/env python3
"""Horn-clause routes of `raspv drasp verify` on checks that Kind2 decided on Lustre or left undecided.

    python3 benchmarks/drasp/drasp_horn.py --set B --route chc -j 2 [--shard K/N] [--limit N]

The sets are
  A       the D-RASP translations of C-RASP programs that Kind2 left undecided against their sources
          (results/direct-20261228.jsonl; exported again here, the reference is the C-RASP source);
  B       the final programs of the undecided D-RASP synthesis runs against their D-RASP references
          (benchmarks/learning/results/synth-drasp-only-20261229);
  sample  checks that Kind2 decided: 100 proved translations as in A, and 50 proved and 50 refuted
          final programs of synthesis as in B.
Each check runs `./raspv drasp verify equivalent P REF --route ROUTE --timeout 120`. One JSON line per
check goes to --out: Kind2's verdict and the verdict, solver, seconds and counterexample of the route.

    python3 benchmarks/drasp/drasp_horn.py --words FILE ... [-j 2]

compares every pair that these files call proved on all words up to length 8 (at most 10,000 words) and 50
longer ones with `drasp compare`, D-RASP references by their C-RASP sources, and adds the outcome to the files.
"""
import argparse
import json
import os
import random
import re
import subprocess
import tempfile
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
RASPV = str(ROOT / 'raspv')
SYNTH = ROOT / 'benchmarks/learning/results/synth-drasp-only-20261229'


def jsonl(path):
    return [json.loads(line) for line in path.read_text().splitlines()]


def translations(verdicts):
    return [{'id': r['input'], 'kind': 'translation', 'program': None, 'reference': r['input'], 'kind2': r['verdict']}
            for r in sorted(jsonl(HERE / 'results/direct-20261228.jsonl'), key=lambda r: r['input'])
            if r['verdict'] in verdicts]


def synthesized(outcomes):
    out = []
    for f in sorted(SYNTH.glob('*.jsonl')):
        for r in jsonl(f):
            if r['outcome'] in outcomes:
                last = r['log'][-1]
                out.append({'id': f"{r['language']}.s{r['seed']}", 'kind': 'synthesis',
                            'program': str((SYNTH / 'programs' / f"{r['language']}.drasp.s{r['seed']}.json").relative_to(ROOT)),
                            'reference': r['reference'], 'kind2': last['verify'].replace('NOT PROVED', 'REFUTED')})
    return out


def checks(name):
    if name == 'A':
        return translations({'UNKNOWN', 'TIMEOUT'})
    if name == 'B':
        return synthesized({'UNKNOWN'})
    rng = random.Random(1)
    refuted = [c for c in synthesized({'NOT PROVED'}) if c['kind2'] == 'REFUTED']
    return (rng.sample(translations({'PROVED'}), 100) + rng.sample(synthesized({'PROVED'}), 50) +
            rng.sample(refuted, min(50, len(refuted))))


def export(source, program):
    """The D-RASP translation of a C-RASP program; None, or the error."""
    r = subprocess.run([RASPV, 'crasp', 'translate', source, '--to', 'drasp', '--json', '--out', program,
                        '--no-check'], cwd=ROOT, capture_output=True, text=True)
    return None if r.returncode == 0 else r.stderr.strip().splitlines()[-3:]


def translated(check, tmp):
    return str(Path(tmp) / (re.sub(r'[^A-Za-z0-9]+', '_', check['id']) + '.json'))


def run(check, a, tmp):
    rec = {'set': a.set, 'route': a.route, **{k: check[k] for k in ('id', 'kind', 'reference', 'kind2')}}
    # RASPV_CHC_SEARCH=0: no search for short counterexamples before the solvers; RASPV_CHC_LEMMAS=0: no mined lemmas.
    rec.update(search=os.environ.get('RASPV_CHC_SEARCH') != '0', lemmas=os.environ.get('RASPV_CHC_LEMMAS') != '0')
    program = check['program']
    if program is None:
        program = translated(check, tmp)
        error = export(check['reference'], program)
        if error is not None:
            return {**rec, 'verdict': 'ERROR', 'error': error}
    start = time.monotonic()
    r = subprocess.run([RASPV, 'drasp', 'verify', 'equivalent', program, check['reference'], '--route', a.route,
                        '--timeout', str(a.timeout)], cwd=ROOT, capture_output=True, text=True)
    rec['seconds'] = round(time.monotonic() - start, 2)
    rec['verdict'] = (r.stdout.strip().splitlines() or ['ERROR'])[-1]
    if rec['verdict'] not in ('PROVED', 'REFUTED', 'UNKNOWN', 'UNSUPPORTED'):
        rec['verdict'] = 'ERROR'
    if rec['verdict'] in ('ERROR', 'UNSUPPORTED'):
        rec['error'] = r.stderr.strip().splitlines()[-3:]
    for key, pattern in (('solver', r'^solver: (\w+)'), ('state', r'^transition system: (\d+)'),
                         ('nonlinear', r'^transition system: .*, (\w+) integer'), ('counterexample', r'^counterexample: (.*)')):
        m = re.search(pattern, r.stderr, re.M)
        if m:
            rec[key] = m.group(1)
    if 'nonlinear' in rec:
        rec['nonlinear'] = rec['nonlinear'] == 'nonlinear'
    if 'counterexample' in rec:
        # raspv stops with an error if the interpreters do not confirm the word.
        rec['length'] = len(rec['counterexample'].split())
    return rec


def compare(pair, sources, tmp):
    """drasp compare for a proved pair (id, program or None, reference): AGREES, or what it printed."""
    name, program, reference = pair
    if program is None:
        program = translated({'id': name}, tmp)
        error = export(reference, program)
        if error is not None:
            return pair, str(error)
    r = subprocess.run([RASPV, 'drasp', 'compare', program, sources.get(reference, reference), '--check-length', '8',
                        '--max-words', '10000', '--random-words', '50', '--max-length', '40'],
                       cwd=ROOT, capture_output=True, text=True)
    lines = (r.stdout + r.stderr).strip().splitlines()
    return pair, 'AGREES' if r.returncode == 0 and 'AGREES' in lines else ' '.join(lines[-2:])


def words(files, jobs):
    sources = {e['file']: e['source'] for e in json.loads((HERE / 'references/manifest.json').read_text())['references']}
    records = {f: jsonl(f) for f in files}

    def pair(r):
        return (r['id'], None if r['kind'] == 'translation' else
                str((SYNTH / 'programs' / f"{r['id'].replace('.s', '.drasp.s')}.json").relative_to(ROOT)), r['reference'])
    pairs = sorted({pair(r) for rs in records.values() for r in rs if r['verdict'] == 'PROVED'}, key=str)
    with tempfile.TemporaryDirectory() as tmp, ThreadPoolExecutor(jobs) as pool:
        outcome = dict(pool.map(lambda p: compare(p, sources, tmp), pairs))
    for f, rs in records.items():
        for r in rs:
            if r['verdict'] == 'PROVED':
                r['words'] = outcome[pair(r)]
        f.write_text(''.join(json.dumps(r) + '\n' for r in rs))
    print(len(pairs), 'proved pairs on words:', dict(Counter(outcome.values())))


def summarize(records):
    print(len(records), 'checks;', 'nonlinear', sum(bool(r.get('nonlinear')) for r in records))
    for (k, kind, v), n in sorted(Counter((r['kind2'], r['kind'], r['verdict']) for r in records).items()):
        print(f'  Kind2 on Lustre {k:8s} {kind:12s} {records[0]["route"]}: {v:12s} {n}')
    print('  contradictions:', [r['id'] for r in records if {r['kind2'], r['verdict']} == {'PROVED', 'REFUTED'}])
    print('  answered by:', dict(Counter(r.get('solver') for r in records if r['verdict'] in ('PROVED', 'REFUTED'))))
    if any('words' in r for r in records):
        print('  proved pairs on short words:', dict(Counter(r.get('words') for r in records if r['verdict'] == 'PROVED')))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('--set', choices=['A', 'B', 'sample'])
    ap.add_argument('--route', default='chc', choices=['kind2', 'kind2-ts', 'chc', 'eldarica', 'z3'])
    ap.add_argument('--out', type=Path)
    ap.add_argument('--timeout', type=int, default=120)
    ap.add_argument('--limit', type=int, help='at most this many checks, spread over the set')
    ap.add_argument('--shard', help='K/N: every N-th check from the K-th on')
    ap.add_argument('--words', nargs='+', type=Path, metavar='FILE')
    ap.add_argument('-j', '--jobs', type=int, default=1)
    a = ap.parse_args()
    if a.words:
        return words(a.words, a.jobs)
    if not a.set or not a.out:
        ap.error('--set and --out are needed')
    todo = checks(a.set)
    if a.limit and len(todo) > a.limit:
        todo = [todo[i * len(todo) // a.limit] for i in range(a.limit)]
    if a.shard:
        k, n = map(int, a.shard.split('/'))
        todo = todo[k - 1::n]
    a.out.parent.mkdir(parents=True, exist_ok=True)
    done = {r['id'] for r in jsonl(a.out)} if a.out.exists() else set()
    with a.out.open('a') as out, tempfile.TemporaryDirectory() as tmp, ThreadPoolExecutor(a.jobs) as pool:
        for f in as_completed([pool.submit(run, c, a, tmp) for c in todo if c['id'] not in done]):
            out.write(json.dumps(f.result()) + '\n')
            out.flush()
    summarize(jsonl(a.out))


if __name__ == '__main__':
    main()
