#!/usr/bin/env python3
"""Measure the circuits that the B-RASP routes hand to ABC (sizes and build times; nothing is solved).

    python3 benchmarks/encoding_sizes.py instances [--lanes 2] [--timeout 900]
    python3 benchmarks/encoding_sizes.py pairs [--lanes 3]
    python3 benchmarks/encoding_sizes.py leftmost [--lanes 2]     # after pairs
    python3 benchmarks/encoding_sizes.py summary

instances: the 102 instances of the route comparison (Fig. 2 of the paper; brasp/results/figure2_rerun_20261117/instances.tsv).  For each
route it runs `brasp.CircuitStudy INPUT ROUTE model.aig` with the jar and the JVM settings of that
run (direct-realizable = D + ABC, one-variable = E + ABC, i.e. 2LTL -> one-variable past LTL -> circuit),
except that both routes get the 512 MB thread stack of the direct route, and records the AIGER header
(latches, AND gates), the 2LTL parameters that CircuitStudy prints (|T| = rows, max |A_t| = max_support,
sum 2^|A_t| = support_cells) and the build time.  Within a family, larger members are skipped after a
timeout or size limit, as in that run.

pairs: the distinct (reference, learned program) pairs of the route cross-check
(benchmarks/learning/results/brasp-routes-20261222/pairs.json, 328 pairs after the rerun of Table 1;
encoding-sizes-20261221 has the 297 pairs of brasp-routes-20261221).  It builds the bad program of the
equivalence check and its circuits exactly as `raspv brasp verify equivalent` does for the routes
`circuit` (brasp.synthesis.VerificationModel -> model.aig) and `one-variable` (VerificationModel ->
bad.brasp -> CircuitStudy one-variable), and runs CircuitStudy direct-realizable on the bad program
for its 2LTL parameters.  It also translates every distinct learned program on its own and counts its
leftmost and rightmost attentions, so that the strict-past operators that the leftmost-to-rightmost
case split introduces can be counted (|T| minus the number of rightmost attentions).

leftmost: for every learned program with a leftmost attention (programs.jsonl), it also translates the
program with each `leftmost(` replaced by `rightmost(`, which has the same operators but needs no case
split; the differences in |T| and in latches are what the case split adds.

Results: benchmarks/learning/results/encoding-sizes-20261222/{instances,pairs,programs,leftmost}.jsonl
(instances with the encoder fixes of 2026-12-22; encoding-sizes-20261221 has the run before them).
Build times are wall-clock times on a machine that may be busy; for these instances the summary
uses the build times recorded by the route comparison instead.
"""
from __future__ import annotations

import argparse
import concurrent.futures as cf
import json
import re
import statistics
import subprocess
import sys
import tempfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BRASP = ROOT / 'brasp'
FIG2 = BRASP / 'results/figure2_rerun_20261117'
JAR = BRASP / 'target/scala-3.5.1/brasp-verification.jar'
PAIRS = ROOT / 'benchmarks/learning/results/brasp-routes-20261222/pairs.json'
OUT = ROOT / 'benchmarks/learning/results/encoding-sizes-20261222'
ROUTES = ('direct-realizable', 'one-variable')
HEADER = re.compile(r'header=aig (\d+) (\d+) (\d+) (\d+) (\d+)')
FIELDS = re.compile(r'\b(rows|states|max_support|support_cells|realizable_cells|frontend_seconds|'
                    r'elimination_seconds|circuit_seconds)=([0-9.]+)')


def jsonl(path):
    return [json.loads(line) for line in Path(path).read_text().splitlines() if line.strip()] if Path(path).exists() else []


def run(cmd, timeout):
    start = time.monotonic()
    try:
        p = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
        return p.returncode, round(time.monotonic() - start, 3), p.stdout + p.stderr
    except subprocess.TimeoutExpired:
        return -999, round(time.monotonic() - start, 3), ''


def aig_header(path):
    with open(path, 'rb') as f:
        m, i, l, o, a = (int(x) for x in f.readline().split()[1:6])
    return {'latches': l, 'ands': a, 'inputs': i}


def circuit_study(cp, source, route, aig, timeout, heap='4g', stack='512m'):
    cmd = ['java', f'-Xmx{heap}', f'-Xss{stack}', '-Ddirect.maxCellSymbols=1000000000000',
           f'-Delimination.cap={2**31 - 1}', '-cp', cp, 'brasp.CircuitStudy', str(source), route, str(aig)]
    code, seconds, output = run(cmd, timeout)
    rec = {'route': route, 'seconds': seconds}
    if code == -999:
        return {**rec, 'status': 'timeout'}
    if code != 0:
        lower = output.lower()
        size = any(t in lower for t in ('exceed', 'too large', 'case split', 'outofmemory', 'cap of'))
        return {**rec, 'status': 'size_limit' if size else 'error', 'detail': output.strip().splitlines()[-1:]}
    fields = {k: float(v) if '.' in v else int(v) for k, v in FIELDS.findall(output)}
    return {**rec, 'status': 'ok', **fields, **aig_header(aig)}


def instances(args):
    OUT.mkdir(parents=True, exist_ok=True)
    log = OUT / 'instances.jsonl'
    done = {(r['task'], r['route']): r for r in jsonl(log)}
    rows = [line.split('\t') for line in (FIG2 / 'instances.tsv').read_text().splitlines() if line.strip()]
    families = {}
    for task, name, rel in rows:
        families.setdefault(task.split('__')[0], []).append((task, name, BRASP / rel))

    def family(route, members):
        out, failed = [], False
        for task, name, path in members:
            if (task, route) in done:
                r = done[(task, route)]
            elif failed:
                r = {'task': task, 'input': name, 'route': route, 'status': 'skipped'}
            else:
                with tempfile.TemporaryDirectory(prefix='encoding-') as tmp:
                    r = {'task': task, 'input': name,
                         **circuit_study(str(JAR), path, route, Path(tmp) / 'model.aig', args.timeout)}
                print(f"{task} {route}: {r['status']} {r.get('latches', '')} {r.get('ands', '')} {r['seconds']}s",
                      flush=True)
            failed = failed or r['status'] in ('timeout', 'size_limit')
            out.append(r)
        return out

    jobs = [(route, members) for members in families.values() for route in ROUTES]
    with cf.ThreadPoolExecutor(args.lanes) as pool, log.open('a') as f:
        for result in pool.map(lambda j: family(*j), jobs):
            for r in result:
                if (r['task'], r['route']) not in done:
                    f.write(json.dumps(r) + '\n'); f.flush()


def classpath():
    return json.loads((BRASP / 'target/rasp-cli-classpath.json').read_text())['classpath']


def attention_counts(path):
    text = re.sub(r'#.*', '', Path(path).read_text())
    return len(re.findall(r'\bleftmost\(', text)), len(re.findall(r'\brightmost\(', text))


def pairs(args):
    OUT.mkdir(parents=True, exist_ok=True)
    cp = classpath()
    todo = json.loads(PAIRS.read_text())
    log, plog = OUT / 'pairs.jsonl', OUT / 'programs.jsonl'
    done = {r['key'] for r in jsonl(log)}
    pdone = {r['program'] for r in jsonl(plog)}

    def one(pair):
        ref, prog = ROOT / pair['reference'], ROOT / pair['program']
        nonempty = all(u['suite'] in ('expressivity', 'subregular') for u in pair['uses'])
        rec = {'key': pair['key'], 'program': pair['program'], 'reference': pair['reference'], 'nonempty': nonempty}
        with tempfile.TemporaryDirectory(prefix='encoding-') as tmp:
            tmp = Path(tmp)
            model = ['java', '-Xss16m', '-cp', cp, 'brasp.synthesis.VerificationModel', 'equivalent', str(ref), str(prog)]
            extra = ['--nonempty'] if nonempty else []
            code, seconds, _ = run(model + [str(tmp / 'model.aig')] + extra, args.timeout)
            rec['direct_build'] = {'code': code, 'seconds': seconds}
            if code == 0:
                rec['direct'] = aig_header(tmp / 'model.aig')
            code, seconds, _ = run(model + [str(tmp / 'bad.brasp')] + extra, args.timeout)
            rec['bad_build'] = {'code': code, 'seconds': seconds}
            if code == 0:
                for route, key in (('one-variable', 'elimination'), ('direct-realizable', 'direct_study')):
                    rec[key] = circuit_study(cp, tmp / 'bad.brasp', route, tmp / f'{route}.aig', args.timeout,
                                             heap='2g', stack='16m')
        prec = None
        if pair.get('_translate'):
            left, right = attention_counts(prog)
            with tempfile.TemporaryDirectory(prefix='encoding-') as tmp:
                study = circuit_study(cp, prog, 'direct-realizable', Path(tmp) / 'p.aig', args.timeout,
                                      heap='2g', stack='16m')
            prec = {'program': pair['program'], 'leftmost': left, 'rightmost': right, **study}
        return rec, prec

    with cf.ThreadPoolExecutor(args.lanes) as pool, log.open('a') as f, plog.open('a') as g:
        jobs = [p for p in todo if p['key'] not in done]
        # One job per distinct program translates it on its own; the others skip that step.
        seen = set(pdone)
        for p in jobs:
            p['_translate'] = p['program'] not in seen
            seen.add(p['program'])
        for i, (rec, prec) in enumerate(pool.map(one, jobs), 1):
            f.write(json.dumps(rec) + '\n'); f.flush()
            if prec and prec['program'] not in pdone:
                pdone.add(prec['program']); g.write(json.dumps(prec) + '\n'); g.flush()
            print(f"[{i}/{len(jobs)}] {Path(rec['program']).name}: direct {rec.get('direct')} "
                  f"elim {(rec.get('elimination') or {}).get('latches')}/{(rec.get('elimination') or {}).get('ands')}",
                  flush=True)


def leftmost(args):
    cp = classpath()
    log = OUT / 'leftmost.jsonl'
    done = {r['program'] for r in jsonl(log)}
    todo = [r for r in jsonl(OUT / 'programs.jsonl')
            if r.get('status') == 'ok' and r['leftmost'] > 0 and r['program'] not in done]

    def one(prec):
        with tempfile.TemporaryDirectory(prefix='encoding-') as tmp:
            variant = Path(tmp) / Path(prec['program']).name
            variant.write_text(re.sub(r'\bleftmost\(', 'rightmost(', (ROOT / prec['program']).read_text()))
            study = circuit_study(cp, variant, 'direct-realizable', Path(tmp) / 'v.aig', args.timeout,
                                  heap='2g', stack='16m')
        return {'program': prec['program'], 'leftmost': prec['leftmost'], 'rightmost': prec['rightmost'],
                'rows': prec['rows'], 'latches': prec['latches'], 'ands': prec['ands'],
                'rightmost_only': {k: study.get(k) for k in ('status', 'rows', 'latches', 'ands', 'max_support')}}

    with cf.ThreadPoolExecutor(args.lanes) as pool, log.open('a') as f:
        for i, rec in enumerate(pool.map(one, todo), 1):
            f.write(json.dumps(rec) + '\n'); f.flush()
            print(f"[{i}/{len(todo)}] {Path(rec['program']).name}: |T| {rec['rows']} vs "
                  f"{rec['rightmost_only']['rows']}, latches {rec['latches']} vs {rec['rightmost_only']['latches']}",
                  flush=True)


def stats(values):
    values = sorted(values)
    return {'n': len(values), 'median': statistics.median(values) if values else None,
            'max': values[-1] if values else None}


def summary(_args):
    out = {}
    recs = jsonl(OUT / 'instances.jsonl')
    by = {}
    for r in recs:
        by.setdefault(r['task'], {})[r['route']] = r
    fig = {}
    for eng, key in (('direct-abc', 'compile_wall_seconds'), ('elim-abc', 'compile_seconds')):
        for r in jsonl(FIG2 / eng / 'rep1.jsonl'):
            fig.setdefault(r['input'], {})[eng] = r.get(key)
    both = [(t, v) for t, v in by.items() if all(v.get(r, {}).get('status') == 'ok' for r in ROUTES)]
    out['instances'] = {
        'built': {r: sum(v.get(r, {}).get('status') == 'ok' for v in by.values()) for r in ROUTES},
        'both_built': len(both),
        **{f'{r}_{k}': stats([v[r][k] for _, v in both]) for r in ROUTES for k in ('latches', 'ands')},
        'ands_ratio_elim_over_direct': stats([v['one-variable']['ands'] / max(1, v['direct-realizable']['ands'])
                                             for _, v in both]),
        'elim_larger_ands': sum(v['one-variable']['ands'] > v['direct-realizable']['ands'] for _, v in both),
        'direct_larger_ands': sum(v['one-variable']['ands'] < v['direct-realizable']['ands'] for _, v in both),
        'not_built': {r: sorted(t for t, v in by.items() if v.get(r, {}).get('status') != 'ok') for r in ROUTES},
    }
    names = {v['direct-realizable']['input']: t for t, v in by.items() if 'direct-realizable' in v}
    times = [(fig[n].get('direct-abc'), fig[n].get('elim-abc')) for n in fig
             if n in names and all(isinstance(x, (int, float)) for x in fig[n].values()) and len(fig[n]) == 2]
    out['instances']['fig2_build_seconds'] = {'direct': stats([d for d, _ in times]), 'elim': stats([e for _, e in times])}

    precs = jsonl(OUT / 'pairs.jsonl')
    ok = [r for r in precs if r.get('direct') and (r.get('elimination') or {}).get('status') == 'ok']
    out['pairs'] = {
        'pairs': len(precs), 'both_built': len(ok),
        'empty_word_decided': sum(r['direct_build']['code'] == 2 for r in precs),
        'direct_latches': stats([r['direct']['latches'] for r in ok]),
        'direct_ands': stats([r['direct']['ands'] for r in ok]),
        'elim_latches': stats([r['elimination']['latches'] for r in ok]),
        'elim_ands': stats([r['elimination']['ands'] for r in ok]),
        'direct_build_seconds': stats([r['direct_build']['seconds'] for r in ok]),
        'elim_build_seconds': stats([r['bad_build']['seconds'] + r['elimination']['seconds'] for r in ok]),
        'max_support': stats([r['direct_study']['max_support'] for r in ok if r.get('direct_study', {}).get('status') == 'ok']),
    }
    progs = [r for r in jsonl(OUT / 'programs.jsonl') if r.get('status') == 'ok']
    left = [r for r in progs if r['leftmost'] > 0]
    out['programs'] = {
        'programs': len(progs), 'with_leftmost': len(left),
        'leftmost_ops': sum(r['leftmost'] for r in progs), 'rightmost_ops': sum(r['rightmost'] for r in progs),
        'past_ops_per_leftmost': stats([(r['rows'] - r['rightmost']) / r['leftmost'] for r in left]),
        'share_of_T_from_leftmost': stats([(r['rows'] - r['rightmost']) / r['rows'] for r in left if r['rows']]),
        'T_with_leftmost': stats([r['rows'] for r in left]),
        'T_without_leftmost': stats([r['rows'] for r in progs if r['leftmost'] == 0]),
        'latches_with_leftmost': stats([r['latches'] for r in left]),
        'latches_without_leftmost': stats([r['latches'] for r in progs if r['leftmost'] == 0]),
    }
    split = [r for r in jsonl(OUT / 'leftmost.jsonl') if r['rightmost_only']['status'] == 'ok']
    out['case_split'] = {
        'programs': len(split),
        'added_past_ops_per_program': stats([r['rows'] - r['rightmost_only']['rows'] for r in split]),
        'added_past_ops_per_leftmost': stats([(r['rows'] - r['rightmost_only']['rows']) / r['leftmost'] for r in split]),
        'added_latches_per_program': stats([r['latches'] - r['rightmost_only']['latches'] for r in split]),
        'latch_ratio': stats([r['latches'] / max(1, r['rightmost_only']['latches']) for r in split]),
    }
    print(json.dumps(out, indent=1))
    return out


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument('part', choices=('instances', 'pairs', 'leftmost', 'summary'))
    p.add_argument('--lanes', type=int, default=2)
    p.add_argument('--timeout', type=float, default=900)
    args = p.parse_args(argv)
    {'instances': instances, 'pairs': pairs, 'leftmost': leftmost, 'summary': summary}[args.part](args)
    return 0


if __name__ == '__main__':
    sys.exit(main())
