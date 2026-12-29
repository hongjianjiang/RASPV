#!/usr/bin/env python3
"""Verify the D-RASP translations of C-RASP programs directly with Kind2, without translating back.

    python3 benchmarks/drasp/drasp_direct.py -j 3 [--pos | --no-pos] [--limit N] [--shard K/N]

The programs are the distinct C-RASP programs whose translations into D-RASP agree with
RASPV's evaluator, as recorded in --check (from drasp_check.py), without placeholder files:
298 whose translations do not read pos and 1,466 whose translations read pos for #< and %.
For each program P, this runs

    ./raspv crasp translate P --to drasp --json --out D.json --no-check
    ./raspv drasp verify equivalent D.json P --timeout 120

and records the verdict, the seconds of each step and the size of the Lustre encoding of D.
The D-RASP files go to a temporary directory. One JSON line per program goes to --out; a
rerun skips the programs recorded there with a verdict other than ERROR. With --shard K/N, only
every N-th program of the list from the K-th on (one Slurm array task each, with its own --out);
--summarize-only on the concatenated files then summarizes all of them.
"""
import argparse
import json
import os
import re
import statistics
import subprocess
import sys
import tempfile
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import drasp_check as dc  # noqa: E402

ROOT = dc.ROOT
RASPV = str(ROOT / 'raspv')
CHECK = ROOT / 'benchmarks/drasp/results/check-20261227.jsonl'
ENCODING = re.compile(r'Lustre encoding: (\d+) streams, at most (\d+) query values per aggregate, (\w+) integer')


def programs(check, pos):
    records = dc.latest(dc.load(check))
    return sorted((r['input'], bool(r['uses_pos'])) for r in records
                  if r['lang'] == 'crasp' and r['verdict'] == 'AGREES' and not dc.placeholder(r['input'])
                  and (pos is None or bool(r['uses_pos']) == pos))


def run(cmd, timeout):
    start = time.monotonic()
    try:
        r = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        return None, round(time.monotonic() - start, 2)
    return r, round(time.monotonic() - start, 2)


def direct(path, uses_pos, timeout, tmp):
    rec = {'input': path, 'uses_pos': uses_pos}
    d = os.path.join(tmp, re.sub(r'[^A-Za-z0-9]+', '_', path) + '.json')
    r, rec['translate_s'] = run([RASPV, 'crasp', 'translate', path, '--to', 'drasp', '--json', '--out', d,
                                 '--no-check'], 600)
    if r is None or r.returncode != 0 or not os.path.exists(d):
        rec['verdict'] = 'ERROR'
        rec['error'] = (r.stderr.strip().splitlines()[-3:] if r is not None else ['translation timed out'])
        return rec
    r, rec['verify_s'] = run([RASPV, 'drasp', 'verify', 'equivalent', d, path, '--timeout', str(timeout)],
                             timeout + 120)
    os.remove(d)
    if r is None:
        rec['verdict'] = 'TIMEOUT'
        return rec
    lines = r.stdout.strip().splitlines()
    rec['verdict'] = lines[-1] if lines else 'ERROR'
    m = ENCODING.search(r.stderr)
    if m:
        rec['streams'], rec['query_values'] = int(m.group(1)), int(m.group(2))
        rec['nonlinear'] = m.group(3) == 'nonlinear'
    for line in r.stderr.splitlines():
        if line.startswith('counterexample:'):
            rec['counterexample'] = line.split(':', 1)[1].strip()
        if line.startswith('outside the Lustre encoding'):
            rec['reason'] = line.split(':', 1)[1].strip()
        if line.startswith('bounded:'):
            rec['bounded'] = line
    if rec['verdict'] not in ('PROVED', 'REFUTED', 'UNKNOWN', 'UNSUPPORTED'):
        rec['error'] = r.stderr.strip().splitlines()[-3:]
        rec['verdict'] = 'ERROR'
    return rec


def summarize(records):
    by = Counter((r['uses_pos'], r['verdict']) for r in records)
    print('programs:', len(records))
    for (pos, verdict), n in sorted(by.items(), key=str):
        print(f"  {'reads pos' if pos else 'no pos   '} {verdict:12s} {n}")
    proved = [r['verify_s'] for r in records if r['verdict'] == 'PROVED']
    if proved:
        print(f"  verify seconds of PROVED: median {statistics.median(proved):.2f}, max {max(proved):.2f}")
    print('  nonlinear encodings:', sum(1 for r in records if r.get('nonlinear')))
    reasons = Counter(r.get('reason', '') for r in records if r['verdict'] == 'UNSUPPORTED')
    for k, v in reasons.most_common(5):
        print('  unsupported:', v, k)


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n\n')[0])
    ap.add_argument('--check', type=Path, default=CHECK)
    ap.add_argument('--out', type=Path, default=ROOT / 'benchmarks/drasp/results/direct.jsonl')
    ap.add_argument('-j', '--jobs', type=int, default=max(1, (os.cpu_count() or 2) // 2))
    ap.add_argument('--timeout', type=int, default=120)
    g = ap.add_mutually_exclusive_group()
    g.add_argument('--pos', dest='pos', action='store_true', default=None, help='only translations that read pos')
    g.add_argument('--no-pos', dest='pos', action='store_false', help='only translations that do not read pos')
    ap.add_argument('--limit', type=int, help='at most this many programs (a spread sample of the list)')
    ap.add_argument('--shard', help='K/N: every N-th program from the K-th on (1 <= K <= N)')
    ap.add_argument('--summarize-only', action='store_true')
    a = ap.parse_args()
    done = {}
    if a.out.exists():
        for line in a.out.read_text().splitlines():
            r = json.loads(line)
            if r['verdict'] != 'ERROR':
                done[r['input']] = r
    todo = [(p, u) for p, u in programs(a.check, a.pos)]
    if a.limit and a.limit < len(todo):
        step = len(todo) / a.limit
        todo = [todo[int(k * step)] for k in range(a.limit)]
    if a.shard:
        k, n = (int(x) for x in a.shard.split('/'))
        if not 1 <= k <= n:
            ap.error('--shard needs K/N with 1 <= K <= N')
        todo = todo[k - 1::n]
    selected = {p for p, _ in todo}
    if not a.summarize_only:
        todo = [(p, u) for p, u in todo if p not in done]
        print(f'{len(todo)} programs to verify, {a.jobs} jobs', file=sys.stderr)
        with tempfile.TemporaryDirectory() as tmp, ThreadPoolExecutor(a.jobs) as ex, a.out.open('a') as out:
            futures = {ex.submit(direct, p, u, a.timeout, tmp): p for p, u in todo}
            for k, f in enumerate(as_completed(futures), 1):
                r = f.result()
                done[r['input']] = r
                out.write(json.dumps(r) + '\n')
                out.flush()
                if k % 25 == 0 or r['verdict'] not in ('PROVED',):
                    print(f"[{k}/{len(todo)}] {r['verdict']} {r['input']} {r.get('verify_s', '')}", file=sys.stderr)
    summarize([r for p, r in done.items() if p in selected])


if __name__ == '__main__':
    main()
