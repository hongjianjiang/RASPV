#!/bin/bash
# One array task per line of ../JOBS (set dialect language): seeds 1-5, protocol of
# benchmarks/learning/results/synth-variants-20261230 (300 words, 10 rounds, 20 min per run, 120 s per check).
# Optional arguments: the seeds, and the folder for the records (test task).
#SBATCH -p cpu
#SBATCH -c 2
#SBATCH --mem=16G
#SBATCH -t 02:00:00
#SBATCH -J cav27-vlearn
#SBATCH -o /home/hongjian/cav27-variants-learn/logs/%A_%a.log
source "$HOME/cav27-variants-learn/benchmarks/variants/results/learn-seeds1-5-20261230/cluster/env.sh"
SEEDS=${1:-1 2 3 4 5}; OUT=$W/${2:-runs}
set -- $(sed -n "${SLURM_ARRAY_TASK_ID}p" $W/JOBS)
F=$OUT/$1.$2.$3.jsonl; mkdir -p $OUT; rm -f "$F"
case $1 in
  flare|classic) data=(--data $L/$1) ;;
  *) data=(--data benchmarks/literature/data --references benchmarks/literature/programs) ;;
esac
note "start $* seeds $SEEDS"
python3 $L/run_synthesize.py "${data[@]}" --languages "$3" --learners "$2" --seeds $SEEDS --rounds 10 \
  --timeout 1200 --verify-timeout 120 --variant-max-length 12 --results "$F" 2>&1 | cut -c1-400
note "end lines=$(wc -l < "$F")"
