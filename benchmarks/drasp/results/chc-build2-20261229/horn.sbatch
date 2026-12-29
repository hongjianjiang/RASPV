#!/bin/bash
# The runs of chc-20261229 again with one build (there, the last ten checks of set A ran with a later build).
# Tasks 1-60: set A with its three routes. Tasks 61-200: the sample and set B, if they are wanted too.
# The routes of drasp verify over Horn clauses (benchmarks/drasp/drasp_horn.py) on checks that Kind2 decided on
# Lustre (sample) or left undecided (A: translations, B: programs of synthesis), 120 s and 2 cores per check.
# Array task = (line of JOBS, shard): JOBS lists name, set, route, search (0 = no search for short
# counterexamples before the solvers), lemmas (0 = no mined lemmas) and options. From a copy of the repository
# with the tools of ~/cav27/cluster/env.sh, after ./raspv build all:
#   sbatch --array=1-60 benchmarks/drasp/results/chc-build2-20261229/horn.sbatch
#SBATCH -p cpu
#SBATCH -c 2
#SBATCH --mem=12G
#SBATCH -t 01:30:00
#SBATCH -J cav27-dhornA
#SBATCH -o benchmarks/drasp/results/chc-build2-20261229/logs/job-%A_%a.log
source "$HOME/cav27/cluster/env.sh"
cd "$SLURM_SUBMIT_DIR"
D=benchmarks/drasp/results/chc-build2-20261229 N=20
i=$((SLURM_ARRAY_TASK_ID - 1))
read -r name set route search lemmas opts <<< "$(sed -n "$((i / N + 1))p" "$D/JOBS")"
export RASPV_CHC_SEARCH=$search RASPV_CHC_LEMMAS=$lemmas
note "start $name shard $((i % N + 1))/$N"
python3 benchmarks/drasp/drasp_horn.py --set "$set" --route "$route" --shard "$((i % N + 1))/$N" $opts \
  --out "$D/shards/$name.$((i % N + 1)).jsonl"
rc=$?; note "end rc=$rc"; exit $rc
