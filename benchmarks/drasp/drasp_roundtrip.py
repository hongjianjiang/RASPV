#!/usr/bin/env python3
"""Translate C-RASP programs into D-RASP and back, and prove every round trip with Kind2.

    python3 benchmarks/drasp/drasp_roundtrip.py -j 3 --macros paper/drasp-roundtrip.tex
    python3 benchmarks/drasp/drasp_roundtrip.py --summarize-only

The programs are the distinct C-RASP programs whose translations into D-RASP agree
with RASPV's evaluator and do not read pos, as recorded in --check
(benchmarks/drasp/results/check-20261227.jsonl, from drasp_check.py), without the
placeholder files that drasp_check.py does not count as programs; the
translations of the other C-RASP programs read pos for #< or %. For each program P,
this runs

    ./raspv crasp translate P --to drasp --json --out D.json --no-check
    ./raspv drasp translate D.json --to crasp --precision p --out B_p.crasp   (p = 0, 1, 2, 3)
    ./raspv crasp verify equivalent P B_0.crasp --timeout 120

and records the sizes of P, D and B_0 (operators and characters), the seconds of each
step, the precisions p at which B_p is B_0 (all of them: the D-RASP programs of these
translations compare averages only with 0, so the translation back does not depend
on p), and the verdict of the default C-RASP route (Kind2 on Lustre). The
translations back go to a temporary directory: C-RASP files under benchmarks/ would
count as programs of the artifact for drasp_check.py.

One JSON line per program goes to --out; a rerun skips the programs recorded there
with a verdict other than ERROR. The summary is printed, and with --macros it is
also written as LaTeX macros for the paper. Exits with 1 if a round trip is not
proved.
"""
import argparse
import json
import math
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
PRECISIONS = (0, 1, 2, 3)
# The tokens of RASPV's C-RASP parser (cli/src/main/scala/raspv/crasp/Parser.scala).
TOKEN = re.compile(r'\s+|/\*.*?\*/|//[^\n]*|(ALPHABET:|#<\(|max\(|min\(|<=|[|&!()=<%#?:+\-,]|[0-9]+'
                   r'|[a-z][a-z0-9_]*|[A-Z_][A-Za-z0-9_]*)', re.S)
OPERATORS = {'|', '&', '!', '(', '<=', '<', '=', '%', '#<(', '#', '?', ':', '+', '-', 'max(', 'min(', ','}
RULE_NAME = re.compile(r'[A-Z][A-Za-z0-9_]*|_[A-Za-z0-9_]*')


def operators(text):
    """The number of operators (rules) of a C-RASP program. As in RASPV's parser, a rule
    begins at a rule name (upper case, or lower case after an underscore) followed by
    `=`, unless the token before it is an operator or the `)` that ends the window of
    `#<(k,l)`: then the name is the left operand of a comparison, as CV in
    `M = CV = C0` and P in `#<(1) P = 1`."""
    tokens, open_, i = [], [], 0
    while i < len(text):
        m = TOKEN.match(text, i)
        if not m:
            raise ValueError(f'no C-RASP token at {text[i:i + 20]!r}')
        token = m.group(1)
        if token in ('(', '#<(', 'max(', 'min('):
            open_.append(token)
        elif token == ')' and open_ and open_.pop() == '#<(':
            token = '#<(...)'
        if token:
            tokens.append(token)
        i = m.end()
    return sum(1 for k in range(len(tokens) - 1)
               if RULE_NAME.fullmatch(tokens[k]) and tokens[k + 1] == '='
               and (k == 0 or tokens[k - 1] not in OPERATORS | {'#<(...)'}))


def programs(check):
    """The C-RASP programs whose recorded translations agree and do not read pos."""
    records = dc.latest(dc.load(check))
    return sorted(r['input'] for r in records if r['lang'] == 'crasp' and r['verdict'] == 'AGREES' and not r['uses_pos']
                  and not dc.placeholder(r['input']))


def recorded(out):
    """The last round trip of every program in out, without those of placeholder files (the run
    of 2026-12-27 took them for programs)."""
    return [r for r in dc.latest(dc.load(out)) if not dc.placeholder(r['input'])]


def run(cmd, timeout):
    start = time.monotonic()
    try:
        r = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        return None, round(time.monotonic() - start, 2)
    return r, round(time.monotonic() - start, 2)


def tail(r):
    return (r.stderr.strip().splitlines() if r is not None else ['timed out'])[-3:]


def roundtrip(path, timeout):
    source = (ROOT / path).read_text()
    rec = {'input': path, 'source_operators': operators(source), 'source_chars': len(source), 'timeout': timeout}
    with tempfile.TemporaryDirectory() as tmp:
        drasp = Path(tmp, 'drasp.json')
        r, rec['export_seconds'] = run([RASPV, 'crasp', 'translate', path, '--to', 'drasp', '--json', '--out',
                                        str(drasp), '--no-check'], 600)
        summary = [json.loads(line) for line in (r.stdout.splitlines() if r else []) if line.startswith('{')]
        if r is None or r.returncode != 0 or not summary or not drasp.exists():
            return dict(rec, verdict='ERROR', step='export', error=tail(r))
        rec['drasp_operations'], rec['uses_pos'] = summary[-1]['operations'], summary[-1]['uses_pos']
        back = {}
        for p in PRECISIONS:
            out = Path(tmp, f'back-{p}.crasp')
            r, seconds = run([RASPV, 'drasp', 'translate', str(drasp), '--to', 'crasp', '--precision', str(p),
                              '--out', str(out)], 600)
            m = r and re.search(r'C-RASP: (\d+) Boolean and (\d+) count rules', r.stderr)
            if r is None or r.returncode != 0 or not m:
                verdict = 'UNSUPPORTED' if r is not None and r.returncode == 1 else 'ERROR'
                return dict(rec, verdict=verdict, step=f'back at precision {p}', error=tail(r))
            back[p] = out.read_text()
            if p == PRECISIONS[0]:
                rec['back_seconds'] = seconds
                rec['back_operators'] = int(m[1]) + int(m[2])
                rec['back_boolean'], rec['back_count'] = int(m[1]), int(m[2])
                rec['back_chars'] = len(back[p])
                rec['accepts_empty'] = 'accepts the empty word' in r.stderr
                rec['back_counted'] = operators(back[p])
        rec['same_precisions'] = [p for p in PRECISIONS if back[p] == back[PRECISIONS[0]]]
        r, rec['verify_seconds'] = run([RASPV, 'crasp', 'verify', 'equivalent', path, str(Path(tmp, 'back-0.crasp')),
                                        '--timeout', str(timeout)], timeout + 600)
        lines = r.stdout.strip().splitlines() if r is not None else []
        rec['verdict'] = lines[-1] if lines and lines[-1] in ('PROVED', 'REFUTED', 'UNKNOWN') else 'ERROR'
        if rec['verdict'] == 'ERROR':
            rec['step'], rec['error'] = 'verify', tail(r)
    return rec


def ratio(x):
    """Two decimals at most, without trailing zeros (4.5, not 4.50)."""
    return f'{x:.2f}'.rstrip('0').rstrip('.')


def summarize(records, macros=None):
    verdicts = Counter(r['verdict'] for r in records)
    sized = [r for r in records if 'back_operators' in r]
    ratios = [r['back_operators'] / r['source_operators'] for r in sized]
    seconds = [r['verify_seconds'] for r in records if r['verdict'] == 'PROVED']
    print(f'{len(records)} round trips: ' + ', '.join(f'{k} {n}' for k, n in sorted(verdicts.items())))
    if sized:
        print(f'operators: source median {statistics.median(r["source_operators"] for r in sized)} max '
              f'{max(r["source_operators"] for r in sized)}, back median {statistics.median(r["back_operators"] for r in sized)} '
              f'max {max(r["back_operators"] for r in sized)}; back/source median {statistics.median(ratios):.2f} '
              f'max {max(ratios):.2f}, {sum(x <= 1 for x in ratios)} not larger')
        print(f'D-RASP operations median {statistics.median(r["drasp_operations"] for r in sized)} max '
              f'{max(r["drasp_operations"] for r in sized)}; the same translation back at precisions '
              f'{list(PRECISIONS)}: {sum(r["same_precisions"] == list(PRECISIONS) for r in sized)}')
    if seconds:
        print(f'Kind2 seconds (proved): median {statistics.median(seconds):.1f}, max {max(seconds):.1f}')
    if macros:
        out = [r'% Generated by benchmarks/drasp/drasp_roundtrip.py; do not edit.']
        def macro(key, value):
            out.append(f'\\newcommand{{\\DraspRoundTrip{key}}}{{{value}}}')
        macro('s', dc.number(len(records)))
        macro('Proved', dc.number(verdicts['PROVED']))
        macro('MedianRatio', ratio(statistics.median(ratios)))
        macro('MaxRatio', ratio(max(ratios)))
        macro('MedianSeconds', f'{statistics.median(seconds):.1f}')
        macro('MaxSeconds', str(math.ceil(max(seconds))))
        Path(macros).write_text('\n'.join(out) + '\n')
        print(f'wrote {macros}')
    return verdicts


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n\n')[0])
    ap.add_argument('--check', type=Path, default=CHECK, help='records of drasp_check.py (default: %(default)s)')
    ap.add_argument('--out', type=Path, default=ROOT / 'benchmarks/drasp/results/roundtrip.jsonl')
    ap.add_argument('-j', '--jobs', type=int, default=max(1, (os.cpu_count() or 2) // 2))
    ap.add_argument('--timeout', type=int, default=120, help='seconds per equivalence check (default 120)')
    ap.add_argument('--summarize-only', action='store_true')
    ap.add_argument('--macros', help='write LaTeX macros here')
    a = ap.parse_args()
    if not a.summarize_only:
        todo = programs(a.check)
        done = {r['input'] for r in dc.latest(dc.load(a.out)) if r['verdict'] != 'ERROR'}
        todo = [p for p in todo if p not in done]
        print(f'{len(todo)} round trips to run', file=sys.stderr)
        # Build the jar once before the workers start, so that they do not build it concurrently.
        subprocess.run([RASPV, 'build'], cwd=ROOT, capture_output=True)
        a.out.parent.mkdir(parents=True, exist_ok=True)
        with open(a.out, 'a') as out, ThreadPoolExecutor(a.jobs) as pool:
            futures = [pool.submit(roundtrip, p, a.timeout) for p in todo]
            for k, f in enumerate(as_completed(futures), 1):
                record = f.result()
                out.write(json.dumps(record) + '\n')
                out.flush()
                if record['verdict'] != 'PROVED' or k % 50 == 0:
                    print(f'[{k}/{len(todo)}] {record["verdict"]} {record["input"]}', file=sys.stderr)
    records = recorded(a.out)
    verdicts = summarize(records, a.macros)
    return 0 if records and verdicts['PROVED'] == len(records) else 1


if __name__ == '__main__':
    sys.exit(main())
