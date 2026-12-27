#!/bin/bash
# Stage 1: one array task per line of $R/JOBS (arm set learner language), as synthesis_job in
# ../COMMANDS.sh. 2 cores and 16 GB per task, so each JVM gets the Mac's default heap (4 GB).
#SBATCH -p cpu
#SBATCH -c 2
#SBATCH --mem=16G
#SBATCH -t 10:00:00
#SBATCH -J cav27-synth
#SBATCH --array=1-272%100
#SBATCH -o /home/hongjian/cav27/cluster/logs/synth-%A_%a.log
source "$HOME/cav27/cluster/env.sh"
set -- $(sed -n "${SLURM_ARRAY_TASK_ID}p" $R/JOBS)
D=$R; extra=()
if [ "$1" = seed ]; then D=$A; extra=(--no-counterexamples); fi
F=$D/$2.$3.$4.jsonl
if [ -f "$F" ] && [ "$(wc -l < "$F")" -ge 5 ]; then note "already done: $*"; exit 0; fi
rm -f "$F"
case $2 in
  flare|classic) data=(--data $L/$2) ;;
  *) data=(--data benchmarks/literature/data --references benchmarks/literature/programs --nonempty) ;;
esac
note "start $*"
python3 $L/run_synthesize.py "${data[@]}" --languages "$4" --learners "$3" --seeds 1 2 3 4 5 \
  --rounds 10 --timeout 1200 --verify-timeout 120 ${extra[@]+"${extra[@]}"} --results "$F" > $D/logs/$2.$3.$4.txt 2>&1
rc=$?; note "end rc=$rc lines=$(wc -l < "$F" 2>/dev/null)"; exit $rc
