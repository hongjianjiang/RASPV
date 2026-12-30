#!/bin/bash
# NOT SUBMITTED. All 75 languages with a C-RASP reference, three dialects, seeds 1-5: one array task per line of
# ../JOBS (set dialect language), 2 cores and 16 GB each, as ../../synth-20261222/cluster/synth.sbatch.
# Before: this commit checked out in ~/cav27 on the cluster, the data sets generated, and the jar built once
# (../../synth-20261222/cluster/build.sbatch), so that the tasks do not rebuild it at the same time.
#   sbatch benchmarks/learning/results/synth-variants-20261230/cluster/synth.sbatch
#SBATCH -p cpu
#SBATCH -c 2
#SBATCH --mem=16G
#SBATCH -t 02:00:00
#SBATCH -J cav27-variants
#SBATCH --array=1-225%100
#SBATCH -o /home/hongjian/cav27/cluster/logs/variants-%A_%a.log
source "$HOME/cav27/benchmarks/learning/results/synth-20261222/cluster/env.sh"
export L=benchmarks/learning
V=$L/results/synth-variants-20261230
set -- $(sed -n "${SLURM_ARRAY_TASK_ID}p" $V/JOBS)
F=$V/seeds1-5/$1.$2.$3.jsonl
if [ -f "$F" ] && [ "$(wc -l < "$F")" -ge 5 ]; then note "already done: $*"; exit 0; fi
mkdir -p "$(dirname "$F")"; rm -f "$F"
case $1 in
  flare|classic) data=(--data $L/$1) ;;
  *) data=(--data benchmarks/literature/data --references benchmarks/literature/programs) ;;
esac
note "start $*"
python3 $L/run_synthesize.py "${data[@]}" --languages "$3" --learners "$2" --seeds 1 2 3 4 5 --rounds 10 \
  --timeout 1200 --verify-timeout 120 --variant-max-length 12 --results "$F"
rc=$?; note "end rc=$rc lines=$(wc -l < "$F" 2>/dev/null)"; exit $rc
