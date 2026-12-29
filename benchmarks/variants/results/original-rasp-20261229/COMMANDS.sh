#!/bin/sh
# The runs behind the original RASP in the paper (App. D). Run from the repository root:
#   sh benchmarks/variants/results/original-rasp-20261229/COMMANDS.sh RASP OUT
# RASP is a clone of https://github.com/tech-srl/RASP at commit 61dde62 and OUT a folder for the logs.
P=$1/paper_examples.rasp; OUT=$2
RASPV=${RASPV:-./raspv}
run() { # NAME ARGUMENTS...
  log=$OUT/$1.log; shift
  { echo "\$ ./raspv $*"; start=$(date +%s); $RASPV "$@" 2>&1; echo "exit code $?"; echo "wall time $(($(date +%s) - start)) s"; } > "$log"
}
run dyck1.T rasp verify equivalent $P benchmarks/learning/reference/classic/dyck-1.crasp --alphabet "( )" --output dyck1_ptf --label T --route chc --max-words 0
run dyck2.T rasp verify equivalent $P benchmarks/variants/references/dyck-2-T.srasp --alphabet "( ) { }" --output dyck2_ptf --label T --route search --max-length 13
