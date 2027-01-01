#!/bin/bash
# After crasp.sbatch: Eldarica and Z3, 120 s each, on the last programs that Kind2 left undecided, on a node of its
# own as in benchmarks/learning/results/synth-20261222/cluster/horn-excl.sbatch.
#SBATCH -p cpu
#SBATCH --exclusive
#SBATCH -N 1
#SBATCH --mem=0
#SBATCH -t 01:00:00
#SBATCH -J cav27-cafter
#SBATCH -o logs/%j.log
source "$HOME/cav27-variants-growing/benchmarks/variants/results/learn-growing-cluster/cluster/env.sh"
export JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=8 -Djava.io.tmpdir=$TMPDIR"
note "start on $(nproc) CPUs"
python3 $L/verify_chc.py --synth $W/crasp --outcomes UNKNOWN --out $W/crasp/chc --routes eldarica z3 --jobs 32
rc=$?; note "end rc=$rc"; exit $rc
