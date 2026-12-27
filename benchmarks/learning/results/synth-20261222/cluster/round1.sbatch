#!/bin/bash
# Stage 2a: round 1 of the C-RASP learner, as round1 in ../COMMANDS.sh. One task per set:
# 0 = FLaRe, 1 = Classic (run_flare.py), 2 = Expressivity and Subregular (run_learning.py, 4 at a time).
#SBATCH -p cpu
#SBATCH -c 8
#SBATCH --mem=64G
#SBATCH -t 24:00:00
#SBATCH -J cav27-round1
#SBATCH --array=0-2
#SBATCH -o /home/hongjian/cav27/cluster/logs/round1-%A_%a.log
source "$HOME/cav27/cluster/env.sh"
case $SLURM_ARRAY_TASK_ID in
  0|1) suite=$([ $SLURM_ARRAY_TASK_ID = 0 ] && echo flare || echo classic)
     note "start $suite"; rm -f $S/$suite.jsonl
     python3 $L/run_flare.py --data $L/$suite --learners crasp --seeds 1 2 3 4 5 --verify --verify-timeout 120 \
       --timeout 7200 --tag crasp-round1-20261222 --programs $S/programs --results $S/$suite.jsonl > $S/log-$suite.txt 2>&1 ;;
  2) note "start literature"  # run_learning.py resumes from its own records
     python3 benchmarks/literature/run_learning.py --jobs 4 --learners crasp --seeds 1 2 3 4 5 --verify-timeout 120 \
       --languages $EXPRESSIVITY_C $SUBREGULAR_C --results $LR/learning.jsonl --programs $LR/programs --work $LR/work \
       >> $LR/log.txt 2>&1 ;;
esac
rc=$?; note "end rc=$rc"; exit $rc
