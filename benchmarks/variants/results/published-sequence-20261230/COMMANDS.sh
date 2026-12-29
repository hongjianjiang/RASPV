#!/bin/sh
# Every word of the ten published Transformer Programs that label sequences. Run from the repository root:
#   sh benchmarks/variants/results/published-sequence-20261230/COMMANDS.sh CLONE OUT
# CLONE is https://github.com/princeton-nlp/TransformerPrograms at commit 59970de; OUT is a folder for the logs.
# KIND-TASK.txt: RASPV on every word. original-KIND-TASK.txt: the original Python code (needs numpy, pandas, scikit-learn).
set -u
HERE=$(dirname "$0"); mkdir -p "$2"
for t in sort reverse hist double_hist most_freq; do for k in rasp rasp_categorical_only; do
  ./raspv rasp verify equivalent "$1/programs/$k/$t/$t.py" benchmarks/variants/references/$t.rasp \
      --outputs sequence --count --timeout 500 > "$2/$k-$t.txt" 2>&1
  python3 "$HERE/compare_original.py" "$1" . $t $k > "$2/original-$k-$t.txt" 2>&1
done; done
