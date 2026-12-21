#!/usr/bin/env bash
# Round 1 on the 38 Subregular languages (2026-12-20), protocol as in learning-20261218: seeds 1-5,
# 300 training words, 20,000 x 5, 120 s per check. One process, next to the synthesis runs of
# benchmarks/learning/results/synth-20261220. Then Horn routes on the Kind2 UNKNOWNs and the
# shortest misclassified word of every refuted program.
set -u
cd "$HOME/work/cav27"
export ABC_BIN="$HOME/work/cav27/abc/abc" KIND2_BIN="$HOME/work/cav27/kind2/bin/kind2"
D=benchmarks/literature/results/learning-20261220
python3 benchmarks/literature/run_learning.py --jobs 1 --seeds 1 2 3 4 5 --verify-timeout 120 \
  --languages sl-no-ab sl-no-aa-bb sl-no-abc sl-no-aab-bba sl-no-abab sl-begin-a-no-bb sl-no-aba-end-b cosl-ab-or-ba cosl-abc sp-no-ab sp-no-aa sp-no-abc sp-no-aba sp-no-abab cosp-aba cosp-ab-or-cb lt-ab-not-ba lt-ab-iff-ba lt-aba-not-bab lt-aa-xor-bb lt-begin-ab-end-ba pt-ab-not-ba pt-ab-iff-ba pt-abc-not-cba pt-ab-xor-cb ltt-two-ab ltt-one-ab ltt-three-a ltt-two-aba mix-ab-then-c cnt-a-eq-2b cnt-a-le-b-le-2a cnt-a-eq-b-plus-c cnt-prefix-a-ge-b cnt-ab-gt-ba mod-len-3 mod-odd-pos-a mod-even-len-end-a \
  --results $D/learning.jsonl --programs $D/programs --work $D/work
python3 benchmarks/learning/verify_chc.py --literature $D/learning.jsonl --out $D/chc --jobs 1 > $D/log-chc.txt 2>&1
python3 benchmarks/literature/witness_lengths.py --results $D/learning.jsonl --chc $D/chc/literature.jsonl --out $D/witness_lengths.jsonl > $D/log-witness.txt 2>&1
