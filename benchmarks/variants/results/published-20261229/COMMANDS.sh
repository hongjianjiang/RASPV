#!/bin/sh
# The runs behind the published Transformer Programs in the paper (Sect. 4). Run from the repository root:
#   sh benchmarks/variants/results/published-20261229/COMMANDS.sh PROGRAMS OUT
# PROGRAMS is a clone of https://github.com/princeton-nlp/TransformerPrograms at commit 59970de (it has no licence,
# so its files are not copied here; manifest.json has their hashes) and OUT a folder for the logs.
# Runs with "search" take 4 threads and at most 14 minutes each on a Mac with an Intel Core i7-1068NG7 (4 cores).
T=$1; OUT=$2; HERE=$(cd "$(dirname "$0")" && pwd); REF=benchmarks/variants/references
RASPV=${RASPV:-./raspv}
unset KIND2_BIN
run() { # NAME ARGUMENTS...
  log=$OUT/$1.log; shift
  { echo "\$ ./raspv $*"; start=$(date +%s); $RASPV "$@" 2>&1; echo "exit code $?"; echo "wall time $(($(date +%s) - start)) s"; } > "$log"
}
for kind in ${KINDS:-rasp rasp_categorical_only}; do for k in ${DYCK:-1 2}; do
  P=$T/programs/$kind/dyck$k/dyck$k.py; R=$REF/dyck-$k-T.srasp; N=$kind-dyck$k
  for step in ${STEPS:-equivalent kind2 subset disjoint original}; do case $step in
    equivalent) run $N.equivalent rasp verify equivalent $P $R --route search --count --timeout 1500 ;;
    # Only Kind2: no short words before it. The reference for Dyck-2 compares depths and thus needs a length bound.
    kind2)      bound=; [ "$k" = 2 ] && bound="--max-length 15"
                run $N.kind2 rasp verify equivalent $P $R --route kind2 --timeout 90 --max-words 0 $bound ;;
    # Counts the words that the program accepts wrongly, and those that both accept.
    subset)     run $N.subset rasp verify subset $P $R --route search --count --timeout 3000 ;;
    disjoint)   run $N.disjoint rasp verify disjoint $P $R --route search --count --timeout 3000 ;;
    # The labels that the original Python code gives to the shortest counterexample.
    original)   python3 -I "$HERE/run_original.py" "$T" "$kind" "$k" > $OUT/$N.original.log 2>&1 ;;
  esac; done
done; done
