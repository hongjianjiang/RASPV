#!/bin/bash
# Before the runs: B-RASP round 1 of classic a-before-b, seed 1, must match the Mac
# (full-20261127: 3210 evaluations, programs/a-before-b.brasp.s1.brasp).
#SBATCH -p cpu
#SBATCH -c 2
#SBATCH --mem=16G
#SBATCH -t 01:00:00
#SBATCH -J cav27-check
#SBATCH -o /home/hongjian/cav27/cluster/logs/check-%j.log
source "$HOME/cav27/cluster/env.sh"
T=$HOME/cav27/cluster/check; mkdir -p $T
python3 $L/run_flare.py --data $L/classic --languages a-before-b --learners brasp --seeds 1 --verify --verify-timeout 600 \
  --timeout 7200 --programs $T/programs --results $T/classic.jsonl > $T/log.txt 2>&1; note "rc=$?"
grep -o '"learn_log": \[[^]]*\]' $T/classic.jsonl
cmp $T/programs/a-before-b.brasp.s1.brasp $L/results/full-20261127/programs/a-before-b.brasp.s1.brasp && note SAME-PROGRAM
