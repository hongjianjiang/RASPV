#!/usr/bin/env python3
"""Compile D-RASP programs into transformers and compare them with RASPV's D-RASP interpreter.

    python3 benchmarks/drasp/drasp_compile.py -j 4 [--max-length 10] [--programs DIR] [--out FILE]

The programs are the D-RASP translations of the B-RASP and C-RASP programs of
benchmarks/learning/tracr_check.py (the Classic references, learned programs that are proved and learned
programs that are refuted) and the four decompiled programs in decompiled/; with --programs, also every
D-RASP program (*.json) in that directory, such as those that `drasp synthesize` learned. For each, this runs

    ./raspv crasp|brasp translate P --to drasp --out D.json --max-length N
    ./raspv drasp compile D.json --max-length N

(every word of up to 8 letters, or fewer if there are more than 10,000, and 50 random longer words).
One JSON line per program goes to --out.
"""
import argparse
import json
import re
import subprocess
import sys
import tempfile
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'benchmarks/learning'))
import tracr_check  # noqa: E402

SIZES = re.compile(r'd_model (\d+), (\d+) layers, at most (\d+) attention heads per layer, FFN width (\d+), '
                   r'(\d+) parameters, .* compiled in ([\d.]+) s')


def check(rec, n, tmp):
    path = rec['program']
    if not path.endswith('.json'):
        out = Path(tmp) / (re.sub(r'\W+', '_', path) + '.json')
        r = subprocess.run(['./raspv', rec['learner'], 'translate', path, '--to', 'drasp', '--out', str(out),
                            '--max-length', str(n), '--check-length', '6'], cwd=ROOT, capture_output=True, text=True)
        rec['translation'] = r.stderr.split()[-1] if r.returncode == 0 else 'ERROR'
        path = str(out)
    r = subprocess.run(['./raspv', 'drasp', 'compile', path, '--max-length', str(n)], cwd=ROOT,
                       capture_output=True, text=True)
    rec['max_length'], rec['verdict'] = n, (r.stdout.split() or ['ERROR'])[-1]
    m = SIZES.search(r.stderr)
    if m:
        rec.update(zip(('d_model', 'layers', 'heads', 'mlp', 'parameters'), map(int, m.groups()[:5])))
        rec['seconds'] = float(m[6])
        rec['margins'] = 'every threshold keeps its margin' in r.stderr
    m = re.search(r'interpreter on all (\d+) words up to length (\d+) and (\d+) random', r.stderr)
    if m:
        rec['words'], rec['check_length'], rec['random_words'] = map(int, m.groups())
    if rec['verdict'] != 'AGREES':
        rec['message'] = r.stderr.strip().splitlines()[-2:]
    return rec


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument('-j', '--jobs', type=int, default=4)
    p.add_argument('--max-length', type=int, default=10)
    p.add_argument('--programs', type=Path, help='a directory with further D-RASP programs')
    p.add_argument('--out', type=Path, default=ROOT / 'benchmarks/drasp/results/compile.jsonl')
    a = p.parse_args()
    todo = [{k: r[k] for k in ('program', 'learner', 'kind')} for r in tracr_check.programs(a.max_length)]
    todo += [{'program': str(f.relative_to(ROOT)), 'learner': 'drasp', 'kind': 'decompiled'}
             for f in sorted((ROOT / 'benchmarks/drasp/decompiled').glob('*.json'))]
    if a.programs:
        todo += [{'program': str(f), 'learner': 'drasp', 'kind': 'learned'}
                 for f in sorted(a.programs.resolve().glob('*.json'))]
    with tempfile.TemporaryDirectory() as tmp, ThreadPoolExecutor(a.jobs) as ex, a.out.open('w') as out:
        records = []
        for r in ex.map(lambda r: check(r, a.max_length, tmp), todo):
            records.append(r)
            out.write(json.dumps(r) + '\n')
            out.flush()
            if r['verdict'] != 'AGREES':
                print(r['verdict'], r['program'], r.get('message', ''))
    for (kind, learner, verdict), k in sorted(Counter((r['kind'], r['learner'], r['verdict']) for r in records).items()):
        print(f'{kind:11} {learner} {verdict:12} {k}')
    print('agree:', sum(r['verdict'] == 'AGREES' for r in records), 'of', len(records))
    print('with a margin at every threshold:', sum(r.get('margins', False) for r in records), 'of', len(records))
    for f in ('layers', 'heads', 'd_model', 'parameters', 'seconds'):
        xs = [r[f] for r in records if f in r]
        print(f'{f}: {min(xs)} to {max(xs)}')


if __name__ == '__main__':
    main()
