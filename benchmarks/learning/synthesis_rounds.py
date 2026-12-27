#!/usr/bin/env python3
"""Runs proved within k rounds of synthesis, with counterexamples and with restarts only.

    python3 benchmarks/learning/synthesis_rounds.py

Reads the 680 synthesis runs behind Table 1 of the 10-page paper (the rerun of 2026-12-22
on all four sets), with counterexamples (synth-20261222) and with a new seed only
(ablation-reseed-20261222), and counts, for k = 1..10, the runs whose check in round k or earlier answered PROVED.  As
in Table 1, a run whose last check was UNKNOWN counts as proved, in its last round,
when the Horn-clause routes prove its final program (chc/ next to the runs).  A round is
one learning attempt and its check; after an UNKNOWN, synthesis retries with the next
seed, and that retry is a round too.

Round 1 here is the first check of synthesis, with Kind2 only.  Column Once of Table 1
counts 20 more runs: the 19 round-1 programs that Kind2 leaves undecided and the
Horn-clause routes prove, and one whose round-1 check timed out inside synthesis but
was proved in the separate round-1 run.
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

RES = Path(__file__).resolve().parent / 'results'
DECIDED = ('PROVED', 'NOT PROVED')
ROUNDS = 10
SYNTH, RESTARTS = 'synth-20261222', 'ablation-reseed-20261222'


def jsonl(path):
    return [json.loads(line) for line in Path(path).read_text().splitlines() if line.strip()]


def horn_answer(r):
    verdicts = {r[s]['verdict'] for s in ('eldarica', 'z3') if r.get(s, {}).get('verdict') in DECIDED}
    assert len(verdicts) <= 1, r['program']
    return verdicts.pop() if verdicts else 'UNKNOWN'


def horn_of(path):
    return {(r['language'], r['seed']): horn_answer(r) for r in jsonl(path)} if path.exists() else {}


def runs():
    """(runs with counterexamples, Horn answers), (runs with restarts only, Horn answers)."""
    # One file per (set, learner, language): <set>.<learner>.<language>.jsonl.
    ce = [r for f in sorted((RES / SYNTH).glob('*.jsonl')) for r in jsonl(f)]
    seed = [r for f in sorted((RES / RESTARTS).glob('*.jsonl')) for r in jsonl(f)]
    return (ce, horn_of(RES / SYNTH / 'chc/synth.jsonl')), (seed, horn_of(RES / RESTARTS / 'chc/synth.jsonl'))


def proved_round(r, horn):
    for x in r['log']:
        if x['verify'] == 'PROVED':
            return x['round']
    if r['outcome'] == 'UNKNOWN' and horn.get((r['language'], r['seed'])) == 'PROVED':
        return r['log'][-1]['round']
    return None


def proved_by_round(learner=None):
    """{'cegis': [proved within 1, ..., 10 rounds], 'restart': [...]}, over all runs or one learner's."""
    out = {}
    for name, (rs, horn) in zip(('cegis', 'restart'), runs()):
        rounds = [proved_round(r, horn) for r in rs if learner in (None, r['learner'])]
        out[name] = [sum(p is not None and p <= k for p in rounds) for k in range(1, ROUNDS + 1)]
    return out


def main():
    (ce, _), (seed, _) = runs()
    print(f'runs: {len(ce)} with counterexamples, {len(seed)} with restarts only')
    for learner in (None, 'brasp', 'crasp'):
        counts = proved_by_round(learner)
        print(learner or 'all', counts)
    return 0


if __name__ == '__main__':
    sys.exit(main())
