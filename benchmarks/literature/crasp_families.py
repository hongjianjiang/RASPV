#!/usr/bin/env python3
"""Parameterized C-RASP verification families, run through every C-RASP route.

    python3 benchmarks/literature/crasp_families.py --out benchmarks/literature/results/families-YYYYMMDD

Each family is an inclusion L(left_k) ⊆ L(right_k) whose answer follows from the
definitions, for k in --ks. A proved family (-chain) and a refuted family (-refute)
share their programs, so one parameter scales both the proof and the shortest
counterexample:

  dyck      D_k = Dyck-1 of depth <= k          D_k ⊆ D_{k+1}            Dyck-1 ⊆ D_k   (a^{k+1} b^{k+1})
  thr       T_k = {w : #a(w) >= k}              T_{k+1} ⊆ T_k            T_k ⊆ T_{k+1}  (a^k)
  mod       M_k = {w : |w| ≡ 0 (mod k)}         M_{2k} ⊆ M_k             M_k ⊆ M_{2k}   (a^k)
  run       R_k = {w : a^k is a factor of w}    R_{k+1} ⊆ R_k            R_k ⊆ R_{k+1}  (a^k)
  slack     S_k = {a^n b^m : n <= m <= n + k}   S_k ⊆ S_{k+1}            S_{k+1} ⊆ S_k  (b^{k+1})
  ratio     Q_k = {w : #a(w) = k #b(w)}         Q_k ⊆ M_{k+1}            Q_k ⊆ M_{2k+2} (a^k b)

The chains need invariants that relate the two programs: equal counts for dyck, thr and
slack, the two position counters modulo 2k and k for mod, and #Run_{k+1} <= #Run_k for run.
The ratio chain needs a modular invariant that relates the counts to the position counter
(#a + #b ≡ position + 1 mod k+1), which the Lustre encoding does not expose to Kind2.
Routes: kind2 (Lustre -> Kind2), kind2-ts (Horn-clause transition system -> Kind2),
eldarica and z3 (Horn clauses); the race of Eldarica and Z3 is derived from their records.
Within a (family, route) series, larger k are skipped after the first undecided instance.
Writes <out>/programs/*.crasp and <out>/results.jsonl (resumable).
"""
from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
RASP = ROOT / 'raspv'
VERDICTS = {0: 'PROVED', 2: 'NOT PROVED', 3: 'UNKNOWN'}
ROUTES = ['kind2', 'kind2-ts', 'eldarica', 'z3']
KS = [1, 2, 4, 8, 16, 32, 64, 128, 256, 512, 1024]


def dyck(k):
    depth = '' if k is None else f' | ({k} < Bal)'
    return f'ALPHABET: a b\n\nCa = #a\nCb = #b\nBal = Ca - Cb\nViol = (Ca < Cb){depth}\nOut = (Ca = Cb) & (#Viol = 0)\n'


def thr(k):
    return f'ALPHABET: a b\n\nCa = #a\nOut = ({k - 1} < Ca)\n'


def mod(k):
    return f'ALPHABET: a b\n\nOut = (%{k} = {k - 1})\n'


def run(k):
    back = [f'A{j} = (1 <= #<({j}) a)' for j in range(1, k)]
    return 'ALPHABET: a b\n\n' + ''.join(l + '\n' for l in back) + \
        'Run = ' + ' & '.join(['a'] + [f'A{j}' for j in range(1, k)]) + '\nOut = (1 <= #Run)\n'


def slack(k):
    return ('ALPHABET: a b\n\nCa = #a\nCb = #b\nLatea = a & (1 <= Cb)\n'
            f'Out = (#Latea = 0) & (Ca <= Cb) & (Cb <= Ca + {k})\n')


def ratio(k):
    return 'ALPHABET: a b\n\nCa = #a\nCb = #b\nOut = (Ca = ' + ' + '.join(['Cb'] * k) + ')\n'


# family -> (left(k), right(k), expected, shortest counterexample length(k) or None)
FAMILIES = {
    'dyck-chain': (lambda k: ('dyck', k), lambda k: ('dyck', k + 1), 'PROVED', None),
    'dyck-refute': (lambda k: ('dyck', None), lambda k: ('dyck', k), 'NOT PROVED', lambda k: 2 * k + 2),
    'thr-chain': (lambda k: ('thr', k + 1), lambda k: ('thr', k), 'PROVED', None),
    'thr-refute': (lambda k: ('thr', k), lambda k: ('thr', k + 1), 'NOT PROVED', lambda k: k),
    'mod-chain': (lambda k: ('mod', 2 * k), lambda k: ('mod', k), 'PROVED', None),
    'mod-refute': (lambda k: ('mod', k), lambda k: ('mod', 2 * k), 'NOT PROVED', lambda k: k),
    'run-chain': (lambda k: ('run', k + 1), lambda k: ('run', k), 'PROVED', None),
    'run-refute': (lambda k: ('run', k), lambda k: ('run', k + 1), 'NOT PROVED', lambda k: k),
    'slack-chain': (lambda k: ('slack', k), lambda k: ('slack', k + 1), 'PROVED', None),
    'slack-refute': (lambda k: ('slack', k + 1), lambda k: ('slack', k), 'NOT PROVED', lambda k: k + 1),
    'ratio-chain': (lambda k: ('ratio', k), lambda k: ('mod', k + 1), 'PROVED', None),
    'ratio-refute': (lambda k: ('ratio', k), lambda k: ('mod', 2 * k + 2), 'NOT PROVED', lambda k: k + 1),
}
MAKE = {'ratio': lambda k: ratio(k), 'dyck': dyck, 'thr': thr, 'mod': mod, 'run': run, 'slack': slack}


def program(out, spec):
    name, k = spec
    path = out / 'programs' / (f'{name}-{k}.crasp' if k is not None else f'{name}.crasp')
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(MAKE[name](k))
    return path


def check(left, right, route, timeout):
    start = time.monotonic()
    try:
        p = subprocess.run([str(RASP), 'crasp', 'verify', 'subset', str(left), str(right), '--route', route,
                            '--timeout', str(timeout)], capture_output=True, text=True, timeout=timeout + 60, cwd=ROOT)
        verdict = VERDICTS.get(p.returncode, 'ERROR')
        text = p.stdout + p.stderr
    except subprocess.TimeoutExpired:
        verdict, text = 'TIMEOUT', ''
    seconds = round(time.monotonic() - start, 2)
    if verdict == 'UNKNOWN' and seconds >= timeout:
        verdict = 'TIMEOUT'
    result = {'verdict': verdict, 'seconds': seconds}
    m = re.search(r'^counterexample: (.*)$', text, re.M)
    if m:
        result['counterexample'] = m.group(1).replace(' ', '')
    if verdict == 'ERROR':
        result['error'] = text.strip()[-300:]
    return result


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument('--out', type=Path, required=True)
    p.add_argument('--families', nargs='+', default=list(FAMILIES))
    p.add_argument('--routes', nargs='+', default=ROUTES)
    p.add_argument('--ks', type=lambda s: [int(x) for x in s.split(',')], default=KS)
    p.add_argument('--timeout', type=int, default=300)
    args = p.parse_args()
    os.environ.setdefault('KIND2_BIN', str(ROOT / 'kind2/bin/kind2'))
    args.out.mkdir(parents=True, exist_ok=True)
    path = args.out / 'results.jsonl'
    done = {(r['family'], r['k'], r['route']): r for r in map(json.loads, path.read_text().splitlines())} \
        if path.exists() else {}
    with path.open('a') as fh:
        for family in args.families:
            left_of, right_of, expected, shortest = FAMILIES[family]
            for route in args.routes:
                for k in args.ks:
                    prev = done.get((family, k, route))
                    if prev is None:
                        left, right = program(args.out, left_of(k)), program(args.out, right_of(k))
                        r = {'family': family, 'k': k, 'route': route, 'expected': expected,
                             'left': left.name, 'right': right.name, 'timeout': args.timeout,
                             **check(left, right, route, args.timeout)}
                        if shortest:
                            r['shortest'] = shortest(k)
                        r['correct'] = r['verdict'] == expected if r['verdict'] in ('PROVED', 'NOT PROVED') else None
                        fh.write(json.dumps(r) + '\n')
                        fh.flush()
                        done[(family, k, route)] = prev = r
                        print(f"{family:13} k={k:<4} {route:9} {r['verdict']:10} {r['seconds']:>7}s "
                              f"{r.get('counterexample', '')[:40]}", flush=True)
                    if prev['verdict'] not in ('PROVED', 'NOT PROVED'):
                        break  # larger k skipped after the first undecided instance


if __name__ == '__main__':
    main()
