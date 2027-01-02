#!/usr/bin/env python3
"""Compare a rerun with the results that the paper reports, which this repository records.

  python3 artifact/compare.py routes OUT               # OUT of brasp/scripts/rerun_figure2.sh (Fig. 2a,b)
  python3 artifact/compare.py crosscheck OUT           # OUT of benchmarks/learning/crosscheck_brasp_routes.py
  python3 artifact/compare.py families OUT             # OUT of benchmarks/literature/crasp_families.py
  python3 artifact/compare.py synthesis NEW RECORDED... # results files of run_synthesize.py (recorded: one per language)
  python3 artifact/compare.py checks NEW RECORDED...    # one JSON record per check, as the scripts in benchmarks/drasp/,
                                                        # benchmarks/variants/sequences/ and tracr_check.py write them

Only what the rerun covers is compared (e.g. the routes, instances or values of k it ran).
Times are not compared: they depend on the machine. A check decided in one run and undecided
in the other can happen near a time limit; a contradiction (one run proves what the other
refutes) must not happen, and the exit code is 1 if one does.
"""
import argparse
import json
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RECORDED = {
    'routes': ROOT / 'brasp/results/figure2_rerun_20261117',
    'crosscheck': ROOT / 'benchmarks/learning/results/brasp-routes-20261222/routes.jsonl',
    # one results.jsonl per family and route, from the cluster run with the mined invariants
    'families': ROOT / 'benchmarks/learning/results/lemma-ablation-20261224/families/lemmas',
}


def jsonl(path):
    return [json.loads(l) for l in Path(path).read_text().splitlines() if l.strip()]


def verdict(v):
    """PROVED, REFUTED or None (undecided); records say NOT PROVED for REFUTED."""
    return {'PROVED': 'PROVED', 'NOT PROVED': 'REFUTED', 'REFUTED': 'REFUTED',
            'empty': 'PROVED', 'nonempty': 'REFUTED'}.get(v)


def show(header, rows):
    widths = [max(len(str(x)) for x in col) for col in zip(header, *rows)]
    for row in [header] + rows:
        print('  '.join(str(x).ljust(w) if i == 0 else str(x).rjust(w) for i, (x, w) in enumerate(zip(row, widths))))


def compare(old, new):
    """old, new: {key: verdict or None} -> decided in old, decided in new, same, contradictions."""
    keys = new.keys() & old.keys()
    return (sum(old[k] is not None for k in keys), sum(new[k] is not None for k in keys),
            sum(old[k] == new[k] for k in keys if new[k] is not None),
            sum(old[k] is not None and new[k] is not None and old[k] != new[k] for k in keys))


def routes(out):
    def passes(folder):  # instance file -> verdict if every pass decided it the same way, else None
        reps = [{r['input']: verdict(r.get('status')) for r in jsonl(p)} for p in sorted(folder.glob('rep*.jsonl'))]
        return {n: v if v and all(p.get(n) == v for p in reps[1:]) else None for n, v in reps[0].items()} if reps else {}
    instances = {l.split('\t')[1] for l in (out / 'instances.tsv').read_text().splitlines() if l.strip()}
    rows, bad = [], 0
    for folder in sorted(p for p in out.iterdir() if p.is_dir() and any(p.glob('rep*.jsonl'))):
        new = {n: v for n, v in passes(folder).items() if n in instances}
        old = {n: v for n, v in passes(RECORDED['routes'] / folder.name).items() if n in instances}
        o, n, same, contra = compare(old, new)
        rows.append((folder.name, len(new), o, n, same, contra))
        bad += contra
    show(('route', 'instances', 'decided (paper)', 'decided (rerun)', 'same verdict', 'contradictions'), rows)
    return bad


def by_route(old_rows, new_rows, key):
    old = {key(r): verdict(r['verdict']) for r in old_rows}
    new = {key(r): verdict(r['verdict']) for r in new_rows}
    rows, bad = [], 0
    for route in sorted({k[-1] for k in new}):
        o, n, same, contra = compare({k: v for k, v in old.items() if k[-1] == route},
                                     {k: v for k, v in new.items() if k[-1] == route})
        tally = Counter(v for k, v in new.items() if k[-1] == route)
        rows.append((route, sum(k[-1] == route for k in new), o, n, tally['PROVED'], tally['REFUTED'], same, contra))
        bad += contra
    show(('route', 'checks', 'decided (paper)', 'decided (rerun)', 'proved', 'refuted', 'same verdict',
          'contradictions'), rows)
    return bad


# The C-RASP families count, as the paper does (benchmarks/paper_claims.py), a refutation only with a
# counterexample within the limit (310 s with the translation), and the race of Eldarica and Spacer.
FAMILY_ROUTES = {'kind2 (Lustre)': ['kind2'], 'kind2-ts (Horn)': ['kind2-ts'], 'eldarica': ['eldarica'],
                 'z3 (Spacer)': ['z3'], 'race of eldarica and z3': ['eldarica', 'z3']}


def families(out):
    def by(rows):
        return {(r['family'], r['k'], r['route']): r for r in rows}

    def decided(r):
        return r is not None and (r['verdict'] == 'PROVED' or (
            verdict(r['verdict']) == 'REFUTED' and r.get('counterexample') and r['seconds'] <= 310))
    new_rows = jsonl(out / 'results.jsonl')
    old = by([r for f in sorted(RECORDED['families'].glob('*/results.jsonl')) for r in jsonl(f)])
    new = by(new_rows)
    # Every family at every k that the rerun reached; larger k of a series are skipped after the
    # first undecided instance, so not every instance has a record for every route.
    sys.path.insert(0, str(ROOT / 'benchmarks/literature'))
    import crasp_families
    instances = [(f, k) for f in crasp_families.FAMILIES for k in sorted({k[1] for k in new})]
    rows = []
    for label, routes in FAMILY_ROUTES.items():
        count = lambda recs: sum(any(decided(recs.get((*i, r))) for r in routes) for i in instances)
        rows.append((label, len(instances), count(old), count(new)))
    show(('route', 'instances', 'decided (paper)', 'decided (rerun)'), rows)
    contra = sum(bool(verdict(r['verdict']) and k in old and verdict(old[k]['verdict'])
                      and verdict(r['verdict']) != verdict(old[k]['verdict'])) for k, r in new.items())
    wrong = sum(r.get('correct') is False for r in new_rows)
    print(f'verdicts that differ from the recorded ones: {contra}; that contradict the families\' definitions: {wrong}')
    return contra + wrong


def synthesis(new_file, old_files):
    key = lambda r: (r['language'], r['learner'], r['seed'])
    new = {key(r): r['outcome'] for r in jsonl(new_file)}
    old = {key(r): r['outcome'] for f in old_files for r in jsonl(f) if key(r) in new}
    label = lambda o: {'NOT PROVED': 'REFUTED'}.get(o, o)
    outcomes = sorted({label(o) for o in list(new.values()) + list(old.values())})
    count = lambda runs: Counter(label(o) for o in runs.values())
    show(('runs', *outcomes), [('paper', *(count(old)[o] for o in outcomes)),
                               ('rerun', *(count(new)[o] for o in outcomes))])
    missing = len(new.keys() - old.keys())
    differ = sorted(k for k in new.keys() & old.keys() if label(new[k]) != label(old[k]))
    print(f'{len(new)} runs, {missing} not in the recorded file, {len(differ)} with another outcome'
          + (': ' + ', '.join(f'{l}/{lr}/seed {s}' for l, lr, s in differ[:10]) if differ else ''))
    # A run proved in one file and refuted at its end in the other is not a contradiction: the
    # learner can take another path after a timeout. Contradictions are within one check only.
    return 0


CHECK = ('id', 'input', 'program', 'relation', 'reference', 'planted', 'route')


def checks(new_file, old_files):
    new_rows, old_rows = jsonl(new_file), [r for f in old_files for r in jsonl(f)]
    fields = [k for k in CHECK if all(k in r for r in new_rows + old_rows)]
    key = lambda r: tuple(str(r[k]) for k in fields)
    decided = lambda r: verdict(r['verdict']) or {'AGREES': 'AGREES', 'DISAGREES': 'DISAGREES'}.get(r['verdict'])
    new, old = ({key(r): decided(r) for r in rows} for rows in (new_rows, old_rows))
    o, n, same, contra = compare(old, new)
    both = len(new.keys() & old.keys())
    show(('checks', 'in the records', 'decided (paper)', 'decided (rerun)', 'same verdict', 'contradictions'),
         [(len(new), both, o, n, same, contra)])
    if not both:
        print('none of these checks is in the recorded files')
    return contra + (not both)


def main():
    p = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    p.add_argument('what', choices=['routes', 'crosscheck', 'families', 'synthesis', 'checks'])
    p.add_argument('new', type=Path)
    p.add_argument('recorded', type=Path, nargs='*')
    a = p.parse_args()
    if a.what == 'routes':
        bad = routes(a.new)
    elif a.what == 'crosscheck':
        bad = by_route(jsonl(RECORDED['crosscheck']), jsonl(a.new / 'routes.jsonl'), lambda r: (r['key'], r['route']))
    elif a.what == 'families':
        bad = families(a.new)
    else:
        if not a.recorded:
            p.error(f'{a.what} needs the recorded results files')
        bad = (synthesis if a.what == 'synthesis' else checks)(a.new, a.recorded)
    print(f'contradictions: {bad}')
    return 1 if bad else 0


if __name__ == '__main__':
    sys.exit(main())
