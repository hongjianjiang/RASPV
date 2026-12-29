#!/usr/bin/env python3
"""Translate the C-RASP references of the synthesis benchmark into D-RASP references.

    python3 benchmarks/drasp/drasp_references.py -j 3

The 75 languages and their C-RASP references are those of the runs in --runs. For each, this runs

    ./raspv crasp translate P --to drasp --json --out references/SET/LANGUAGE.json

which also compares the translation with P on short and random words, and records in
references/manifest.json the source, its SHA-256, the SHA-256 of the translation, and the verdict
and seconds of `./raspv drasp verify equivalent references/SET/LANGUAGE.json P` (120 seconds).
The references serve `drasp verify` and `drasp synthesize`, and
benchmarks/learning/run_synthesize.py --drasp-references references/SET.
"""
import argparse
import hashlib
import json
import subprocess
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
RASPV = str(ROOT / 'raspv')


def sha256(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def make(job):
    group, language, source, out, timeout = job
    target = out / group / f'{language}.json'
    target.parent.mkdir(parents=True, exist_ok=True)
    r = subprocess.run([RASPV, 'crasp', 'translate', source, '--to', 'drasp', '--json', '--out', str(target)],
                       cwd=ROOT, capture_output=True, text=True)
    rec = {'set': group, 'language': language, 'file': str(target.relative_to(ROOT)), 'source': source,
           'source_sha256': sha256(ROOT / source)}
    if r.returncode != 0:
        return {**rec, 'verdict': 'ERROR', 'error': r.stderr.strip().splitlines()[-3:]}
    rec['sha256'] = sha256(target)
    start = time.monotonic()
    v = subprocess.run([RASPV, 'drasp', 'verify', 'equivalent', str(target), source, '--timeout', str(timeout)],
                       cwd=ROOT, capture_output=True, text=True)
    return {**rec, 'verdict': (v.stdout.strip().splitlines() or ['ERROR'])[-1],
            'seconds': round(time.monotonic() - start, 2)}


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('--runs', type=Path, default=ROOT / 'benchmarks/learning/results/synth-drasp-20261228')
    ap.add_argument('--out', type=Path, default=HERE / 'references')
    ap.add_argument('--timeout', type=int, default=120)
    ap.add_argument('-j', '--jobs', type=int, default=2)
    a = ap.parse_args()
    out = a.out.resolve()
    jobs = []
    for f in sorted(a.runs.glob('*.jsonl')):
        r = json.loads(f.read_text().splitlines()[0])
        jobs.append((f.name.split('.')[0], r['language'], r['reference'], out, a.timeout))
    with ThreadPoolExecutor(a.jobs) as pool:
        records = list(pool.map(make, jobs))
    (out / 'manifest.json').write_text(json.dumps({'references': records}, indent=1) + '\n')
    for verdict, n in sorted(Counter(r['verdict'] for r in records).items()):
        print(f'{verdict:12s} {n}')
    for r in records:
        if r['verdict'] != 'PROVED':
            print(' ', r['set'], r['language'], r['verdict'], *r.get('error', []))


if __name__ == '__main__':
    main()
