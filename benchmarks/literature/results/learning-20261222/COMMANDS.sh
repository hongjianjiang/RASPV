#!/usr/bin/env bash
# Round 1 of the C-RASP learner on Expressivity and Subregular, 2026-12-22 (run on the MPI-INF cluster on
# 2026-12-23): see benchmarks/learning/results/synth-20261222/COMMANDS.sh (stage 2) and its cluster/ folder,
# which made learning.jsonl, programs/, chc/, chc-all/ and witness_lengths.jsonl. B-RASP round 1 stays in
# learning-20261218 (Expressivity) and learning-20261220 (Subregular).
#
# By hand, on the Mac (evaluator only): words that separate three refuted or undecided programs from their
# references where witness_lengths.jsonl has none (no error in the exhaustive split, no decoded word):
#  - dyck1-depth-12 s5 (the program of all five runs of learning-20261218): Kind2 UNKNOWN, Z3 refutes it in
#    111 s, Eldarica is UNKNOWN at 120 s; it accepts a^13 b^13 (as before).
#  - dwyer-universality s4 (the same program as in learning-20261218): Eldarica refutes it in 76 s, Z3 is
#    UNKNOWN at 120 s (on the Mac, Z3 refuted it in 147 s); it accepts n^6 p^11 (as before).
#  - subseq-ab s1: Kind2 refutes it with the counterexample b b b c b b b a c b, which the record does not
#    keep (./raspv crasp verify equivalent REF PROG prints it); no error up to length 9, so length 10 is shortest.
set -u
cd "$(dirname "$0")/../../../.."
D=benchmarks/literature/results/learning-20261222
check() {  # language word programs...
  local lang=$1 w=$2; shift 2
  for f in "$@"; do
    printf '{"language": "%s", "program": "%s", "word": "%s", "accepts": %s}\n' "$lang" "$f" "$w" \
      "$(./raspv crasp eval "$f" "$w" 2>/dev/null | tail -1)"
  done
}
{ check dyck1-depth-12 aaaaaaaaaaaaabbbbbbbbbbbbb benchmarks/literature/programs/crasp/dyck1-depth-12.crasp \
    $D/programs/dyck1-depth-12.crasp.s5.crasp
  check dwyer-universality nnnnnnppppppppppp benchmarks/literature/programs/crasp/dwyer-universality.crasp \
    $D/programs/dwyer-universality.crasp.s4.crasp
  check subseq-ab bbbcbbbacb benchmarks/literature/programs/crasp/subseq-ab.crasp $D/programs/subseq-ab.crasp.s1.crasp
} > $D/horn-witnesses.jsonl
