#!/bin/bash
# D-RASP synthesis with D-RASP references (run_synthesize.py --learners drasp --drasp-references), the jobs
# of synth-drasp-20261228 with benchmarks/drasp/references instead of the C-RASP references: the protocol of
# synth-20261222 (Table 2 of the paper), on its 75 languages with a C-RASP reference (FLaRe 4, Classic 12, Expressivity 21,
# Subregular 38): 300 training words, seeds 1-5, up to 10 rounds, the learner's default budget (20,000
# iterations x 5 restarts), 20 minutes per run and 120 s per check. drasp synthesize verifies every program
# against the D-RASP reference (drasp verify, Kind2 on Lustre); it has no restarts-only arm. One
# array task per line of JOBS (set, language), 2 cores and 16 GB each, as the C-RASP runs of synth-20261222.
# On the MPI-INF Slurm cluster, from a copy of the repository, with the tools of ~/cav27/cluster/env.sh; build first
# (./raspv build all):
#   mkdir -p benchmarks/learning/results/synth-drasp-only-20261229/logs
#   sbatch benchmarks/learning/results/synth-drasp-only-20261229/synth.sbatch
#SBATCH -p cpu
#SBATCH -c 2
#SBATCH --mem=16G
#SBATCH -t 03:00:00
#SBATCH -J cav27-donly
#SBATCH --array=1-75
#SBATCH -o benchmarks/learning/results/synth-drasp-only-20261229/logs/job-%A_%a.log
source "$HOME/cav27/cluster/env.sh"
cd "$SLURM_SUBMIT_DIR"  # env.sh changes to ~/cav27; the D-RASP code is in the folder of the submission
D=$L/results/synth-drasp-only-20261229
mkdir -p "$D/logs" "$D/programs"
set -- $(sed -n "${SLURM_ARRAY_TASK_ID}p" "$D/JOBS")
F=$D/$1.drasp.$2.jsonl
if [ -f "$F" ] && [ "$(wc -l < "$F")" -ge 5 ]; then note "already done: $*"; exit 0; fi
rm -f "$F"
case $1 in
  flare|classic) data=(--data "$L/$1") ;;
  *) data=(--data benchmarks/literature/data --references benchmarks/literature/programs) ;;
esac
data+=(--drasp-references "benchmarks/drasp/references/$1")
note "start $*"
python3 $L/run_synthesize.py "${data[@]}" --languages "$2" --learners drasp --seeds 1 2 3 4 5 \
  --rounds 10 --timeout 1200 --verify-timeout 120 --results "$F" --programs "$D/programs" \
  > "$D/logs/$1.drasp.$2.txt" 2>&1
rc=$?; note "end rc=$rc lines=$(wc -l < "$F" 2>/dev/null)"; exit $rc
