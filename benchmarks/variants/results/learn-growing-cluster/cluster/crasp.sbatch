#!/bin/bash
# The loop of L_C in the synthesis table (benchmarks/learning/results/synth-20261222) with the growing search as its
# learner: Kind2 in the loop, no trial of short words, one counterexample per round, no bounded comparison; then
# crasp-after.sbatch. One array task per line of ../JOBS-crasp (set language), seeds 1-5.
#SBATCH -p cpu
#SBATCH -c 2
#SBATCH --mem=16G
#SBATCH -t 02:00:00
#SBATCH -J cav27-cgrow
#SBATCH -o logs/%A_%a.log
source "$HOME/cav27-variants-growing/benchmarks/variants/results/learn-growing-cluster/cluster/env.sh"
export JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$TMPDIR"
SEEDS=${1:-1 2 3 4 5}; OUT=$W/${2:-crasp}
set -- $(sed -n "${SLURM_ARRAY_TASK_ID}p" $W/JOBS-crasp)
F=$OUT/$1.crasp-search.$2.jsonl; mkdir -p "$OUT"; rm -f "$F"
case $1 in
  flare|classic) data=(--data $L/$1) ;;
  *) data=(--data benchmarks/literature/data --references benchmarks/literature/programs) ;;
esac
note "start $* seeds $SEEDS"
python3 $L/run_synthesize.py "${data[@]}" --languages "$2" --learners crasp-search --seeds $SEEDS --rounds 10 \
  --timeout 1200 --verify-timeout 120 --variant-learner growing --variant-more-words 0 --variant-route kind2 \
  --variant-max-words 0 --results "$F" 2>&1 | cut -c1-400
rc=${PIPESTATUS[0]}; note "end rc=$rc lines=$(cat "$F" 2>/dev/null | wc -l)"; exit $rc
