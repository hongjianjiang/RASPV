#!/usr/bin/env python3
"""Counterexample-guided synthesis (`raspv <learner> synthesize`) on every
language of a suite that has a reference program for the learner.

Each run starts from the same 300 training words as run_flare.py (empty word
dropped for C-RASP), learns, verifies equivalence with the reference, adds the
decoded counterexample, and repeats for up to --rounds rounds. One JSON record
per (language, learner, seed), with every round's record from --log.

  python3 benchmarks/learning/run_synthesize.py --data benchmarks/learning/classic \\
      --learners brasp crasp --seeds 1 2 3 4 5 --results results/synth/classic.jsonl
"""
import argparse
import json
import os
import signal
from pathlib import Path
import subprocess
import tempfile
import time

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
RASP = ROOT / 'raspv'
VARIANTS = {'rasp': 'rasp', 'rasp-l': 'py', 's-rasp': 'srasp',  # raspv rasp synthesize --dialect, file extension
            'crasp-search': 'crasp'}  # C-RASP by the search of the other three, not by the learner of raspv crasp synthesize
OUTCOME = {0: 'PROVED', 2: 'NOT PROVED', 3: 'UNKNOWN'}


def reference_for(manifest, lang, learner, references=None, drasp_references=None):
    if learner == 'drasp':  # D-RASP programs are verified against the C-RASP reference unless D-RASP ones are given
        if drasp_references is not None:
            ref = drasp_references / f'{lang}.json'
            return ref.resolve() if ref.exists() else None
        learner = 'crasp'
    if learner in VARIANTS:  # against the C-RASP reference, or else the B-RASP one
        return (reference_for(manifest, lang, 'crasp', references)
                or reference_for(manifest, lang, 'brasp', references))
    if references is not None:  # a directory <learner>/<lang>.<learner>, as in benchmarks/literature/programs
        ref = references / learner / f'{lang}.{learner}'
        return ref.resolve() if ref.exists() else None
    ref = manifest['languages'][lang].get('reference', {}).get(learner)
    if ref is None and (HERE / 'reference' / f'{lang}.{learner}').exists():
        ref = (HERE / 'reference' / f'{lang}.{learner}').relative_to(ROOT)
    return ROOT / ref if ref else None


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument('--data', type=Path, default=HERE / 'flare')
    p.add_argument('--languages', nargs='+')
    p.add_argument('--learners', nargs='+', default=['brasp', 'crasp'], choices=['brasp', 'crasp', 'drasp', *VARIANTS])
    p.add_argument('--seeds', nargs='+', type=int, default=[1])
    p.add_argument('--train-size', type=int, default=300)
    p.add_argument('--rounds', type=int, default=10)
    p.add_argument('--iters', type=int, default=20000)
    p.add_argument('--restarts', type=int, default=5)
    p.add_argument('--verify-timeout', type=int, default=600)
    p.add_argument('--timeout', type=int, default=4 * 3600, help='seconds per synthesize run')
    p.add_argument('--results', type=Path, required=True)
    p.add_argument('--programs', type=Path)
    p.add_argument('--references', type=Path,
                   help='reference programs in <dir>/<learner>/<language>.<learner> instead of the manifest '
                        '(Expressivity: --data benchmarks/literature/data --references benchmarks/literature/programs)')
    p.add_argument('--drasp-references', type=Path,
                   help='D-RASP: verify against the D-RASP programs <dir>/<language>.json instead of the C-RASP '
                        'references (benchmarks/drasp/references/<set>)')
    p.add_argument('--drasp-fallback', metavar='ROUTES',
                   help='D-RASP: drasp synthesize --fallback ROUTES (off in the runs of synth-drasp-*)')
    p.add_argument('--drasp-learner', choices=['template', 'bottom-up', 'growing'], default='template',
                   help='D-RASP: drasp synthesize --learner (template unless given, as in the older runs)')
    p.add_argument('--drasp-more-words', type=int, help='D-RASP: drasp synthesize --more-words (its default unless given)')
    p.add_argument('--drasp-search', action='store_true', help='D-RASP: drasp synthesize --search (--no-search unless given)')
    p.add_argument('--nonempty', action='store_true',
                   help='B-RASP: ignore the empty word when verifying (languages whose data never contain it)')
    p.add_argument('--variant-max-length', type=int, metavar='N',
                   help='RASP, RASP-L, S-RASP: after an UNKNOWN of the solvers, compare on every word of up to N letters')
    p.add_argument('--variant-learner', choices=['bottom-up', 'growing'], default='bottom-up',
                   help='RASP, RASP-L, S-RASP, crasp-search: rasp synthesize --learner (default: %(default)s)')
    p.add_argument('--variant-route', help='the same: --route of the check in the loop (its default, chc, unless given)')
    p.add_argument('--variant-max-words', type=int,
                   help='the same: --max-words, the shortest words tried before the solver (its default unless given)')
    p.add_argument('--variant-more-words', type=int, help='the same: --more-words (its default unless given)')
    p.add_argument('--no-counterexamples', action='store_true',
                   help='ablation: run the same loop without adding counterexamples (every round only '
                        'changes the seed)')
    args = p.parse_args()
    manifest = json.loads((args.data / 'manifest.json').read_text())
    languages = args.languages or sorted(manifest['languages'])
    programs = args.programs or args.results.parent / 'programs'
    programs.mkdir(parents=True, exist_ok=True)
    args.results.parent.mkdir(parents=True, exist_ok=True)
    with args.results.open('a') as out, tempfile.TemporaryDirectory() as tmp:
        for lang in languages:
            alphabet = manifest['languages'][lang]['alphabet']
            for learner in args.learners:
                reference = reference_for(manifest, lang, learner, args.references, args.drasp_references)
                if reference is None:
                    continue
                for seed in args.seeds:
                    rows = [l for l in (args.data / lang / 'train.csv').read_text().splitlines() if l.strip()]
                    if learner != 'brasp':
                        rows = [r for r in rows if r.strip() not in ('+,', '-,')]
                    train = Path(tmp) / 'train.csv'
                    train.write_text('\n'.join(rows[:args.train_size]) + '\n')
                    log = Path(tmp) / 'rounds.jsonl'
                    program = programs / f'{lang}.{learner}.s{seed}.{"json" if learner == "drasp" else VARIANTS.get(learner, learner)}'
                    cmd = [str(RASP), learner, 'synthesize', '--data', str(train), '--alphabet', alphabet,
                           '--reference', str(reference), '--out', str(program), '--log', str(log),
                           '--seed', str(seed), '--iters', str(args.iters), '--restarts', str(args.restarts),
                           '--rounds', str(args.rounds), '--timeout', str(args.verify_timeout)]
                    if learner in VARIANTS:  # its search has no iterations or restarts
                        cmd = [str(RASP), 'rasp', 'synthesize', '--dialect', learner.removesuffix('-search'), '--data', str(train), '--alphabet', alphabet,
                               '--reference', str(reference), '--out', str(program), '--log', str(log), '--seed', str(seed),
                               '--rounds', str(args.rounds), '--timeout', str(args.verify_timeout),
                               '--learner', args.variant_learner]
                        if args.variant_more_words is not None:
                            cmd += ['--more-words', str(args.variant_more_words)]
                        if args.variant_route:
                            cmd += ['--route', args.variant_route]
                        if args.variant_max_words is not None:
                            cmd += ['--max-words', str(args.variant_max_words)]
                        if args.variant_max_length:
                            cmd += ['--max-length', str(args.variant_max_length)]
                    if args.no_counterexamples:
                        if learner == 'drasp' or learner in VARIANTS:
                            raise SystemExit(f'{learner} synthesize has no --no-counterexamples')
                        cmd.append('--no-counterexamples')
                    if learner == 'drasp' and args.drasp_fallback:
                        cmd += ['--fallback', args.drasp_fallback]
                    if learner == 'drasp':  # both explicit: the defaults of drasp synthesize are the opposite
                        cmd += ['--search' if args.drasp_search else '--no-search', '--learner', args.drasp_learner]
                        if args.drasp_more_words is not None:
                            cmd += ['--more-words', str(args.drasp_more_words)]
                    if args.nonempty and learner == 'brasp':
                        cmd.append('--nonempty')
                    start = time.monotonic()
                    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
                                            start_new_session=True)
                    try:
                        stdout, stderr = proc.communicate(timeout=args.timeout)
                        outcome = OUTCOME.get(proc.returncode, 'error')
                        tail = stdout.strip().splitlines()[-1:] + stderr.strip().splitlines()[-1:]
                    except subprocess.TimeoutExpired:
                        # Kill the whole group: raspv's learner JVM and Kind2 outlive the wrapper otherwise.
                        os.killpg(proc.pid, signal.SIGKILL)
                        proc.communicate()
                        outcome, tail = 'timeout', []
                    rounds = [json.loads(l) for l in log.read_text().splitlines()] if log.exists() else []
                    for r in rounds:  # raspv prints REFUTED since 2026-12-21; results keep the earlier label
                        if r.get('verify') == 'REFUTED':
                            r['verify'] = 'NOT PROVED'
                    record = {'language': lang, 'learner': learner, 'seed': seed, 'outcome': outcome,
                              'rounds': len(rounds), 'counterexamples': [r['counterexample'] for r in rounds
                                                                         if 'counterexample' in r],
                              'seconds': round(time.monotonic() - start, 2),
                              'first_round': rounds[0] if rounds else None, 'log': rounds,
                              'reference': str(reference.relative_to(ROOT)), 'tail': tail,
                              'iters': args.iters, 'restarts': args.restarts, 'train_words': len(rows[:args.train_size]),
                              'no_counterexamples': args.no_counterexamples,
                              'nonempty': args.nonempty and learner == 'brasp'}
                    if learner == 'drasp' and (args.drasp_fallback or args.drasp_search):
                        record.update(fallback=args.drasp_fallback, search=args.drasp_search)
                    if learner == 'drasp' and args.drasp_learner != 'template':
                        record['drasp_learner'] = args.drasp_learner
                    if learner == 'drasp' and args.drasp_more_words is not None:
                        record['drasp_more_words'] = args.drasp_more_words
                        del record['iters'], record['restarts']
                    if learner in VARIANTS:
                        del record['iters'], record['restarts']
                        record['max_length'] = args.variant_max_length
                        if args.variant_learner != 'bottom-up' or args.variant_more_words is not None:
                            record.update(variant_learner=args.variant_learner, variant_more_words=args.variant_more_words)
                        if args.variant_route or args.variant_max_words is not None:
                            record.update(variant_route=args.variant_route, variant_max_words=args.variant_max_words)
                    out.write(json.dumps(record) + '\n')
                    out.flush()
                    print(f"{lang:24} {learner} s{seed} {outcome:10} rounds={len(rounds)} "
                          f"cex={record['counterexamples']} {record['seconds']}s", flush=True)


if __name__ == '__main__':
    main()
