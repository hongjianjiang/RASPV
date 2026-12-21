#!/usr/bin/env bash
# Round 1 on Expressivity with the protocol of FLaRe and Classic: seeds 1-5 (the run of
# 2026-12-03 had seeds 1-3 and 300 s per check), 300 training words, 20,000 x 5, 120 s per
# check (Kind2 for C-RASP, ABC with --nonempty for B-RASP). One process; started after the
# C-RASP families run (families-20261218) ends. Kind2 UNKNOWNs then go to the Horn-clause routes.
set -u
cd "$HOME/work/cav27"
export ABC_BIN="$HOME/work/cav27/abc/abc" KIND2_BIN="$HOME/work/cav27/kind2/bin/kind2"
while kill -0 12202 2>/dev/null; do sleep 60; done
D=benchmarks/literature/results/learning-20261218
python3 benchmarks/literature/run_learning.py --jobs 1 --seeds 1 2 3 4 5 --verify-timeout 120 \
  --languages dyck1-depth-1 dyck1-depth-2 dyck1-depth-3 dyck1-depth-4 dyck1-depth-12 aaaa-star abab-star abcde-plus abd-bc ends-ac-star shuffle-2 anbncndn dwyer-absence dwyer-existence dwyer-universality dwyer-bounded-existence-2 dwyer-response dwyer-precedence dwyer-absence-between subseq-ab subseq-abc subseq-abcd factor-aba factor-abba \
  --results $D/learning.jsonl --programs $D/programs --work $D/work

# Afterwards (2026-12-19): the Kind2 UNKNOWNs of round 1 through the Horn-clause routes (120 s each,
# one at a time), and the shortest misclassified word of every refuted program.
python3 benchmarks/learning/verify_chc.py --literature $D/learning.jsonl --out $D/chc --jobs 1 > $D/log-chc.txt 2>&1
python3 benchmarks/literature/witness_lengths.py --results $D/learning.jsonl --chc $D/chc/literature.jsonl --out $D/witness_lengths.jsonl > $D/log-witness.txt 2>&1
# The Horn routes refute the five depth-12 Dyck programs and dwyer-universality s4 with Z3, but
# Eldarica finds no derivation within 120 s, so no counterexample is decoded. Words that separate
# them from the reference, checked with the evaluator: a^13 b^13 (from the 2026-12-06 run, Eldarica,
# 300 s) for depth 12, and n^6 p^11 (found by a breadth-first search over the program's counters,
# capped at 6) for dwyer-universality s4, which errs on no word of its exhaustive split (length <= 9).
check() {  # language word programs...
  local lang=$1 w=$2; shift 2
  for f in "$@"; do
    printf '{"language": "%s", "program": "%s", "word": "%s", "accepts": %s}\n' "$lang" "$f" "$w" \
      "$(./rasp crasp eval "$f" "$w" 2>/dev/null | tail -1)"
  done
}
{ check dyck1-depth-12 aaaaaaaaaaaaabbbbbbbbbbbbb benchmarks/literature/programs/crasp/dyck1-depth-12.crasp \
    $D/programs/dyck1-depth-12.crasp.s*.crasp
  check dwyer-universality nnnnnnppppppppppp benchmarks/literature/programs/crasp/dwyer-universality.crasp \
    $D/programs/dwyer-universality.crasp.s4.crasp; } > $D/horn-witnesses.jsonl

# 2026-12-19, after a restart of the Mac (no other job running): the two programs that both Horn
# routes left UNKNOWN on the loaded machine (dyck1-depth-2 s3 and s4), again with 120 s; Eldarica
# proves both. paper_claims.py takes these records over the ones in chc/.
python3 -c "import json,sys; [sys.stdout.write(l) for l in open('$D/learning.jsonl') if (lambda r: r['learner']=='crasp' and r['language']=='dyck1-depth-2' and r['seed'] in (3,4))(json.loads(l))]" > $D/chc-recheck/input.jsonl
python3 benchmarks/learning/verify_chc.py --literature $D/chc-recheck/input.jsonl --out $D/chc-recheck --jobs 1
