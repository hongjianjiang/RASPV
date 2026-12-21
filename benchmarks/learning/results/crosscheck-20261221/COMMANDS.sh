#!/usr/bin/env bash
# Wider cross-checks of 2026-12-21: every route on every check that synthesis poses, on all 100 languages.
#
# (1) C-RASP (Table 1): the routes eldarica, z3, kind2-ts and kind2 (120 s each, two programs at a time)
#     on every round-1 C-RASP program of Expressivity and Subregular whose (reference, program) pair was
#     not already checked as the final program of a synthesis run (synth-20261218/chc, synth-20261220/chc,
#     which ran the same four routes). FLaRe and Classic: chc-20261209 (round 1 and final programs).
# (2) B-RASP: the four routes of crosscheck_brasp_routes.py on every fitting round-1 program and every
#     final program of synthesis on all four sets (--all-sets), from scratch.
#
#   nohup caffeinate -is bash benchmarks/learning/results/crosscheck-20261221/COMMANDS.sh \
#     > benchmarks/learning/results/crosscheck-20261221/log-all.txt 2>&1 &
set -u
cd "$HOME/work/cav27"
export ABC_BIN="$HOME/work/cav27/abc/abc" KIND2_BIN="$HOME/work/cav27/kind2/bin/kind2"
L=benchmarks/learning
LIT=benchmarks/literature/results
D=$L/results/crosscheck-20261221
for set in 20261218:synth-20261218 20261220:synth-20261220; do
  date=${set%%:*}; synth=${set#*:}
  python3 $L/verify_chc.py --literature $LIT/learning-$date/learning.jsonl --all-literature \
    --known $L/results/$synth/chc/synth.jsonl --out $LIT/learning-$date/chc-all \
    --routes eldarica z3 kind2-ts kind2 --timeout 120 --jobs 2 > $D/log-chc-$date.txt 2>&1
done
date -u +"crasp-done %Y-%m-%dT%H:%M:%SZ" >> $D/STAGES
python3 $L/crosscheck_brasp_routes.py --all-sets --out $L/results/brasp-routes-20261221 > $D/log-brasp.txt 2>&1
date -u +"brasp-done %Y-%m-%dT%H:%M:%SZ" >> $D/STAGES
