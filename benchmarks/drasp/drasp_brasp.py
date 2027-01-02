#!/usr/bin/env python3
"""Verify the D-RASP translations of B-RASP programs against their B-RASP programs, for words of every length.

    python3 benchmarks/drasp/drasp_brasp.py -j 2 --out OUT.jsonl [--route kind2] [--limit N] [--shard K/N]
    python3 benchmarks/drasp/drasp_brasp.py -j 2 --out OUT2.jsonl --route chc --open-in OUT.jsonl

The programs are the distinct B-RASP programs whose translations into D-RASP agree with RASPV's evaluator, as
recorded in --check (from drasp_check.py). For each program P, this runs

    ./raspv brasp translate P --to drasp --json --out D.json --no-check
    ./raspv drasp verify equivalent D.json P --route ROUTE --timeout 120

where D.json is encoded with latches for its Attention selectors (DraspLustre) and P by its direct circuit, which
shares no code with the translation. One JSON line per program goes to --out; with --then ROUTE2 ROUTE3 --then-out OUT2
the programs that --route leaves undecided are tried with ROUTE2 and then ROUTE3 at once, family by family in increasing size. A rerun skips the programs recorded
there with a verdict other than ERROR. --open-in takes only the programs that another file leaves undecided. Programs
with more than --large selectors are their own group in the summary. RASPV names another command than ./raspv.
"""
import argparse
import json
import os
import re
import statistics
import subprocess
import sys
import tempfile
import threading
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import drasp_check as dc  # noqa: E402

ROOT = dc.ROOT
RASPV = os.environ.get('RASPV', str(ROOT / 'raspv')).split()
CHECK = ROOT / 'benchmarks/drasp/results/check-20261227.jsonl'
VERDICTS = ('PROVED', 'REFUTED', 'UNKNOWN', 'UNSUPPORTED')
PATTERNS = (('streams', r'^Lustre encoding: (\d+) streams'), ('query_values', r'at most (\d+) query values'),
            ('state', r'^transition system: (\d+)'), ('solver', r'^solver: (\w+)'), ('trivial', r'^property: (simplified to true)'),
            ('counterexample', r'^counterexample: (.*)'), ('confirmed', r'^(on it, .*)'), ('bounded', r'^(bounded: .*)'),
            ('note', r'^(note: .*)'), ('reason', r'^(?:outside|the reference is outside)[^:]*: (.*)'))


def programs(check):
    return sorted(((r['input'], r['origin'], r['selects'], r['operations']) for r in dc.latest(dc.load(check))
                   if r['lang'] == 'brasp' and r['verdict'] == 'AGREES' and not dc.placeholder(r['input'])))


def run(cmd, timeout):
    start = time.monotonic()
    try:
        r = subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        r = None
    return r, round(time.monotonic() - start, 2)


def check(program, a, tmp):
    path, origin, selects, operations = program
    rec = {'input': path, 'origin': origin, 'selects': selects, 'operations': operations, 'route': a.route}
    d = os.path.join(tmp, re.sub(r'[^A-Za-z0-9]+', '_', path)[-150:] + '.json')
    r, rec['translate_s'] = run([*RASPV, 'brasp', 'translate', path, '--to', 'drasp', '--json', '--out', d,
                                 '--no-check'], 600)
    if r is None or r.returncode != 0 or not os.path.exists(d):
        return {**rec, 'verdict': 'ERROR', 'error': r.stderr.strip().splitlines()[-3:] if r else ['translation: 600 s']}
    rec['drasp_bytes'] = os.path.getsize(d)
    r, rec['verify_s'] = run([*RASPV, 'drasp', 'verify', 'equivalent', d, path, '--route', a.route, '--timeout',
                              str(a.timeout)], a.timeout + 180)
    os.remove(d)
    if r is None:
        # The encoding took the time: the solver stops by itself.
        return {**rec, 'verdict': 'TIMEOUT'}
    rec['verdict'] = (r.stdout.strip().splitlines() or ['ERROR'])[-1]
    if 'UNKNOWN: timeout' in r.stderr:
        rec['verdict'] = 'UNKNOWN'  # the solver did not stop by itself
    if rec['verdict'] not in VERDICTS:
        rec['verdict'] = 'ERROR'
        rec['error'] = [line[:300] for line in r.stderr.strip().splitlines()[:3] + r.stderr.strip().splitlines()[-2:]]
    solver_error = re.search(r'^\(error.*', r.stderr, re.M)
    if solver_error:
        # Z3 goes on after a clause that it rejects, so its answer then is not one about the whole system.
        rec['verdict'], rec['error'] = 'ERROR', [f"{rec['verdict']} after {solver_error.group(0)[:300]}"]
    for key, pattern in PATTERNS:
        m = re.search(pattern, r.stderr, re.M)
        if m:
            rec[key] = int(m.group(1)) if m.group(1).isdigit() and key != 'counterexample' else m.group(1)[:400]
    if rec['verdict'] == 'REFUTED':
        rec['interpreters_differ'] = ('interpreter accepts' in rec.get('confirmed', '')) != (
            'reference accepts' in rec.get('confirmed', ''))
    return rec


def family(program):
    """The name without its sizes for a program of a family with parameters (name__k-3), otherwise its own name."""
    path = program[0]
    return re.sub(r'(?<=-)\d+', 'N', path) if re.search(r'__.*-\d+', path) and '/rand' not in path else path


def chains(todo, a, tmp):
    """All routes, each family as one job in increasing size; the programs of references come first."""
    lock = threading.Lock()
    files = {a.route: a.out, **{route: a.then_out for route in a.then}}
    done = {route: {} for route in files}
    for route, file in files.items():
        for line in file.read_text().splitlines() if file.exists() else []:
            r = json.loads(line)
            if r['verdict'] != 'ERROR' and r['route'] == route:
                done[route][r['input']] = r

    def verdict(p, route, rec=None):
        if p[0] in done[route]:
            return done[route][p[0]]['verdict']
        r = rec or check(p, argparse.Namespace(route=route, timeout=a.timeout), tmp)
        with lock:
            done[route][p[0]] = r
            with files[route].open('a') as out:
                out.write(json.dumps(r) + '\n')
            if r['verdict'] != 'PROVED' or route != a.route:
                print(route, r['verdict'], r['input'], r.get('verify_s', ''), file=sys.stderr, flush=True)
        return r['verdict']

    def chain(ps):
        open_ = 0
        for p in sorted(ps, key=lambda p: (p[3], p[2])):
            if open_ >= a.give_up:
                if done[a.route].get(p[0], {}).get('verdict') != 'PROVED':
                    verdict(p, a.then[-1], {'input': p[0], 'origin': p[1], 'selects': p[2], 'operations': p[3],
                                        'route': a.then[-1], 'verdict': 'NOT RUN'})
                continue
            v = verdict(p, a.route)
            for k, route in enumerate(a.then):
                if v not in ('UNKNOWN', 'TIMEOUT'):
                    break
                before = done[a.then[k - 1]].get(p[0], {}) if k else {}
                # The Horn-clause routes share the transition system: if it was not ready in time, no solver started.
                skipped = k and before['verdict'] in ('UNKNOWN', 'TIMEOUT') and 'state' not in before
                v = verdict(p, route, {**{x: before[x] for x in ('input', 'origin', 'selects', 'operations')},
                                       'route': route, 'verdict': before['verdict'],
                                       'reason': 'no transition system in time'} if skipped else None)
            if v in ('UNKNOWN', 'TIMEOUT'):
                open_ += 1
            elif v in ('PROVED', 'REFUTED'):
                open_ = 0

    groups = {}
    for p in todo:
        groups.setdefault(family(p), []).append(p)
    order = sorted(groups.values(), key=lambda ps: (ps[0][1] != 'reference', len(ps) > 1, ps[0][0]))
    with ThreadPoolExecutor(a.jobs) as ex:
        list(ex.map(chain, order))
    for p in todo:
        yield p, [(route, done[route].get(p[0], {})) for route in files]


def summarize_chains(rows, a):
    table = Counter()
    for (path, origin, selects, _), records in rows:
        records = [(route, r) for route, r in records if r]
        final = [(route, r) for route, r in records if r['verdict'] not in ('UNKNOWN', 'TIMEOUT')] or records[-1:]
        by = 'open' if not final else final[0][1]['verdict']
        if by in ('PROVED', 'REFUTED'):
            by += f' by {final[0][0]}' + (' (simplified to true before it)' if 'trivial' in final[0][1] else '')
        table[origin, f'more than {a.large} selectors' if selects > a.large else '', by] += 1
    for (origin, large, by), n in sorted(table.items(), key=str):
        print(f'  {origin:10s} {by} {n} {large}')
    print('  all', len(rows))


def summarize(records, large):
    print('programs:', len(records))
    for name, rs in (('', [r for r in records if r['selects'] <= large]),
                     (f'more than {large} selectors: ', [r for r in records if r['selects'] > large])):
        for (origin, v), n in sorted(Counter((r['origin'], r['verdict']) for r in rs).items()):
            print(f'  {name}{origin:10s} {v:12s} {n}')
        print(f'  {name}all', dict(Counter(r['verdict'] for r in rs)))
        seconds = [r['verify_s'] for r in rs if r['verdict'] == 'PROVED']
        if seconds:
            print(f'  {name}verify seconds of PROVED: median {statistics.median(seconds):.2f}, max {max(seconds):.2f}')
    for k, n in Counter(re.sub(r'\d+', 'N', r.get('reason', '')) for r in records if r['verdict'] == 'UNSUPPORTED').most_common(5):
        print('  unsupported:', n, k)
    for r in records:
        if r['verdict'] in ('REFUTED', 'ERROR'):
            print('  ', r['verdict'], r['input'], r.get('counterexample', r.get('error')))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('--check', type=Path, default=CHECK)
    ap.add_argument('--out', type=Path, required=True)
    ap.add_argument('-j', '--jobs', type=int, default=2)
    ap.add_argument('--timeout', type=int, default=120)
    ap.add_argument('--route', default='kind2', choices=['kind2', 'kind2-ts', 'chc', 'eldarica', 'z3'])
    ap.add_argument('--limit', type=int, help='at most this many programs, spread over the list')
    ap.add_argument('--shard', help='K/N: every N-th program from the K-th on (1 <= K <= N)')
    ap.add_argument('--open-in', type=Path, help='only the programs that this file leaves undecided')
    ap.add_argument('--then', nargs='+', choices=['chc', 'eldarica', 'z3'],
                    help='the routes for what --route leaves undecided, one after the other')
    ap.add_argument('--then-out', type=Path, help='the records of --then')
    ap.add_argument('--give-up', type=int, default=3, metavar='N', help='with --then: after N sizes in a row of a '
                    'family that all routes leave undecided, record its larger sizes as NOT RUN in --then-out')
    ap.add_argument('--large', type=int, default=100)
    ap.add_argument('--max-selects', type=int, help='only programs with at most this many selectors')
    ap.add_argument('--min-selects', type=int, default=0, help='only programs with at least this many selectors')
    ap.add_argument('--summarize-only', action='store_true')
    a = ap.parse_args()
    done = {}
    if a.out.exists():
        for line in a.out.read_text().splitlines():
            r = json.loads(line)
            if r['verdict'] != 'ERROR':
                done[r['input']] = r
    todo = [p for p in programs(a.check) if a.min_selects <= p[2] and (a.max_selects is None or p[2] <= a.max_selects)]
    if a.open_in:
        open_ = {r['input'] for r in map(json.loads, a.open_in.read_text().splitlines())
                 if r['verdict'] in ('UNKNOWN', 'TIMEOUT')}
        todo = [p for p in todo if p[0] in open_]
    if a.limit and a.limit < len(todo):
        step = len(todo) / a.limit
        todo = [todo[int(k * step)] for k in range(a.limit)]
    if a.shard:
        k, n = (int(x) for x in a.shard.split('/'))
        todo = todo[k - 1::n]
    if a.then:
        if not a.then_out:
            ap.error('--then needs --then-out')
        with tempfile.TemporaryDirectory() as tmp:
            summarize_chains(list(chains(todo, a, tmp)), a)
        return
    selected = {p[0] for p in todo}
    if not a.summarize_only:
        todo = [p for p in todo if p[0] not in done]
        print(f'{len(todo)} programs to verify, {a.jobs} jobs', file=sys.stderr)
        with tempfile.TemporaryDirectory() as tmp, ThreadPoolExecutor(a.jobs) as ex, a.out.open('a') as out:
            futures = [ex.submit(check, p, a, tmp) for p in todo]
            for k, f in enumerate(as_completed(futures), 1):
                r = f.result()
                done[r['input']] = r
                out.write(json.dumps(r) + '\n')
                out.flush()
                if k % 50 == 0 or r['verdict'] != 'PROVED':
                    print(f"[{k}/{len(todo)}] {r['verdict']} {r['input']} {r.get('verify_s', '')}", file=sys.stderr)
    summarize([r for p, r in done.items() if p in selected], a.large)


if __name__ == '__main__':
    main()
