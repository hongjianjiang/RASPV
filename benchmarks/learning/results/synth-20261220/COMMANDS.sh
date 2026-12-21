#!/usr/bin/env bash
# Runs of 2026-12-20: synthesis on the 38 Subregular languages (benchmarks/literature/subregular.py:
# 30 star-free languages in the MLRegTest classes, 8 counting or modular ones with a C-RASP reference
# only), with the protocol of the other sets: 300 training words, seeds 1-5, up to 10 rounds, default
# budget (20,000 x 5), 20 minutes per run and 120 s per check, both learners, with counterexamples
# (this directory) and with a new seed only (../ablation-reseed-20261220). B-RASP checks ignore the
# empty word (--nonempty). Three processes, one per (language, learner).
#
# Stages run one after the other; a finished stage is skipped when the script is started again.
#   nohup caffeinate -is bash benchmarks/learning/results/synth-20261220/COMMANDS.sh \
#     >> benchmarks/learning/results/synth-20261220/log-all.txt 2>&1 &
set -u
cd "$HOME/work/cav27"
export ABC_BIN="$HOME/work/cav27/abc/abc" KIND2_BIN="$HOME/work/cav27/kind2/bin/kind2"
L=benchmarks/learning
R=$L/results/synth-20261220
A=$L/results/ablation-reseed-20261220
mkdir -p "$R" "$A"
touch $R/STAGES
stamp() { date -u +"$1 %Y-%m-%dT%H:%M:%SZ" >> $R/STAGES; }
finished() { grep -q "^$1 " $R/STAGES; }
stamp start
BRASP="sl-no-ab sl-no-aa-bb sl-no-abc sl-no-aab-bba sl-no-abab sl-begin-a-no-bb sl-no-aba-end-b cosl-ab-or-ba cosl-abc sp-no-ab sp-no-aa sp-no-abc sp-no-aba sp-no-abab cosp-aba cosp-ab-or-cb lt-ab-not-ba lt-ab-iff-ba lt-aba-not-bab lt-aa-xor-bb lt-begin-ab-end-ba pt-ab-not-ba pt-ab-iff-ba pt-abc-not-cba pt-ab-xor-cb ltt-two-ab ltt-one-ab ltt-three-a ltt-two-aba mix-ab-then-c"
CRASP="sl-no-ab sl-no-aa-bb sl-no-abc sl-no-aab-bba sl-no-abab sl-begin-a-no-bb sl-no-aba-end-b cosl-ab-or-ba cosl-abc sp-no-ab sp-no-aa sp-no-abc sp-no-aba sp-no-abab cosp-aba cosp-ab-or-cb lt-ab-not-ba lt-ab-iff-ba lt-aba-not-bab lt-aa-xor-bb lt-begin-ab-end-ba pt-ab-not-ba pt-ab-iff-ba pt-abc-not-cba pt-ab-xor-cb ltt-two-ab ltt-one-ab ltt-three-a ltt-two-aba mix-ab-then-c cnt-a-eq-2b cnt-a-le-b-le-2a cnt-a-eq-b-plus-c cnt-prefix-a-ge-b cnt-ab-gt-ba mod-len-3 mod-odd-pos-a mod-even-len-end-a"

subregular_synthesis() {  # result directory, then extra flags for run_synthesize.py
  local D=$1; shift
  { for x in $BRASP; do echo "brasp $x"; done; for x in $CRASP; do echo "crasp $x"; done; } |
    xargs -P 3 -L 1 sh -c 'F='"$D"'/subregular.$0.$1.jsonl
      [ -f "$F" ] && [ "$(wc -l < "$F")" -ge 5 ] && exit 0  # finished (language, learner): skip
      rm -f "$F"
      python3 '"$L"'/run_synthesize.py --data benchmarks/literature/data \
      --references benchmarks/literature/programs --nonempty --languages "$1" --learners "$0" \
      --seeds 1 2 3 4 5 --rounds 10 --timeout 1200 --verify-timeout 120 '"$*"' \
      --results "$F" >> '"$D"'/log-$0.txt 2>&1'
}

# --- stage 1: synthesis with counterexamples --------------------------------------------------------
if ! finished ce-done; then
  subregular_synthesis $R
  stamp ce-done
fi

# --- stage 2: synthesis with a new seed only ---------------------------------------------------------
if ! finished seed-done; then
  subregular_synthesis $A --no-counterexamples
  stamp seed-done
fi

# --- stage 3: Horn-clause routes on the final C-RASP programs ---------------------------------------
if ! finished horn-done; then
  python3 $L/verify_chc.py --synth $R --out $R/chc --routes eldarica z3 kind2-ts kind2 > $R/log-chc.txt 2>&1
  python3 $L/verify_chc.py --synth $A --outcomes UNKNOWN --out $A/chc > $A/log-chc.txt 2>&1
  stamp horn-done
fi
stamp all-done
