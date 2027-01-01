#!/bin/bash
# One array task per line of ../JOBS (learner set dialect language): seeds 1-5, protocol of ../../learn-seeds1-5-20261230
# (300 words, 10 rounds, 20 min per run, 120 s per check). Optional arguments: the seeds, and the folder (test task).
#SBATCH -p cpu
#SBATCH -c 2
#SBATCH --mem=16G
#SBATCH -t 02:00:00
#SBATCH -J cav27-vgrow
#SBATCH -o logs/%A_%a.log
source "$HOME/cav27-variants-growing/benchmarks/variants/results/learn-growing-cluster/cluster/env.sh"
export JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$TMPDIR"
SEEDS=${1:-1 2 3 4 5}; OUT=$W/${2:-runs}
set -- $(sed -n "${SLURM_ARRAY_TASK_ID}p" $W/JOBS)
F=$OUT/$1/$2.$3.$4.jsonl; mkdir -p "$OUT/$1"; rm -f "$F"
case $2 in
  flare|classic) data=(--data $L/$2) ;;
  new) data=(--data benchmarks/random_languages/data --references benchmarks/random_languages/references) ;;
  *) data=(--data benchmarks/literature/data --references benchmarks/literature/programs) ;;
esac
note "start $* seeds $SEEDS"
python3 $L/run_synthesize.py "${data[@]}" --languages "$4" --learners "$3" --seeds $SEEDS --rounds 10 \
  --timeout 1200 --verify-timeout 120 --variant-max-length 12 --variant-learner "$1" --results "$F" 2>&1 | cut -c1-400
rc=${PIPESTATUS[0]}; note "end rc=$rc lines=$(cat "$F" 2>/dev/null | wc -l)"; exit $rc
