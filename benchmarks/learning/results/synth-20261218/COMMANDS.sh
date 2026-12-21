#!/usr/bin/env bash
# Runs of 2026-12-18: synthesis on the 25 Expressivity languages (benchmarks/literature without the
# 11 languages that Classic also contains) with the protocol of FLaRe and Classic: 300 training
# words, seeds 1-5, up to 10 rounds, default budget (20,000 x 5), 20 minutes per run
# (--timeout 1200) and 120 s per check (--verify-timeout 120), both learners, with
# counterexamples (this directory) and with a new seed only (../ablation-reseed-20261218).
# B-RASP checks ignore the empty word (--nonempty): Expressivity data never contain it, as for
# the earlier round-1 runs of run_learning.py. Three processes, one per (language, learner).
#
# Stages run one after the other; a finished stage is skipped when the script is started again.
#   nohup caffeinate -is bash benchmarks/learning/results/synth-20261218/COMMANDS.sh \
#     > benchmarks/learning/results/synth-20261218/log-all.txt 2>&1 &
set -u
cd "$HOME/work/cav27"
export ABC_BIN="$HOME/work/cav27/abc/abc" KIND2_BIN="$HOME/work/cav27/kind2/bin/kind2"
L=benchmarks/learning
R=$L/results/synth-20261218
A=$L/results/ablation-reseed-20261218
mkdir -p "$R" "$A"
touch $R/STAGES
stamp() { date -u +"$1 %Y-%m-%dT%H:%M:%SZ" >> $R/STAGES; }
finished() { grep -q "^$1 " $R/STAGES; }
stamp start
BRASP="dyck1-depth-1 dyck1-depth-2 abcde-plus abd-bc ends-ac-star dwyer-absence dwyer-existence
  dwyer-universality dwyer-bounded-existence-2 dwyer-response dwyer-precedence dwyer-absence-between
  subseq-ab subseq-abc subseq-abcd factor-aba factor-abba"
CRASP="dyck1-depth-12 dyck1-depth-4 dyck1-depth-3 dyck1-depth-2 dyck1-depth-1 aaaa-star abab-star
  abcde-plus abd-bc shuffle-2 anbncndn dwyer-absence dwyer-existence dwyer-universality
  dwyer-bounded-existence-2 dwyer-precedence subseq-ab subseq-abc subseq-abcd factor-aba factor-abba"

expressivity_synthesis() {  # result directory, then extra flags for run_synthesize.py
  local D=$1; shift
  { for x in $BRASP; do echo "brasp $x"; done; for x in $CRASP; do echo "crasp $x"; done; } |
    xargs -P 3 -L 1 sh -c 'F='"$D"'/expressivity.$0.$1.jsonl
      [ -f "$F" ] && [ "$(wc -l < "$F")" -ge 5 ] && exit 0  # finished (language, learner): skip
      rm -f "$F"
      python3 '"$L"'/run_synthesize.py --data benchmarks/literature/data \
      --references benchmarks/literature/programs --nonempty --languages "$1" --learners "$0" \
      --seeds 1 2 3 4 5 --rounds 10 --timeout 1200 --verify-timeout 120 '"$*"' \
      --results "$F" >> '"$D"'/log-$0.txt 2>&1'
}

# --- stage 1: synthesis with counterexamples --------------------------------------------------------
if ! finished ce-done; then
  expressivity_synthesis $R
  stamp ce-done
fi

# --- stage 2: synthesis with a new seed only ---------------------------------------------------------
if ! finished seed-done; then
  expressivity_synthesis $A --no-counterexamples
  stamp seed-done
fi

# --- stage 3: Horn-clause routes on the final C-RASP programs ---------------------------------------
if ! finished horn-done; then
  python3 $L/verify_chc.py --synth $R --out $R/chc --routes eldarica z3 kind2-ts kind2 > $R/log-chc.txt 2>&1
  python3 $L/verify_chc.py --synth $A --outcomes UNKNOWN --out $A/chc > $A/log-chc.txt 2>&1
  stamp horn-done
fi
stamp all-done
