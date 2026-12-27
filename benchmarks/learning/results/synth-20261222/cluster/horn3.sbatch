#!/bin/bash
# Stage 3 (after synth.sbatch and round1.sbatch): the Horn-clause routes on the final C-RASP programs
# of both arms, and all four C-RASP routes on every round-1 C-RASP program of Expressivity and Subregular.
# 16 checks at a time, 2 cores each (resubmitted so on 2026-12-23 after 5 minutes with 4; verify_chc.py resumes).
#SBATCH -p cpu
#SBATCH -c 32
#SBATCH --mem=128G
#SBATCH -t 24:00:00
#SBATCH -J cav27-horn3
#SBATCH -o /home/hongjian/cav27/cluster/logs/horn3-%j.log
source "$HOME/cav27/cluster/env.sh"
note start
python3 $L/verify_chc.py --synth $R --out $R/chc --routes eldarica z3 kind2-ts kind2 --jobs 16 > $R/log-chc.txt 2>&1; note "synth rc=$?"
python3 $L/verify_chc.py --synth $A --outcomes UNKNOWN --out $A/chc --jobs 16 > $A/log-chc.txt 2>&1; note "ablation rc=$?"
python3 $L/verify_chc.py --literature $LR/learning.jsonl --all-literature --known $R/chc/synth.jsonl \
  --out $LR/chc-all --routes eldarica z3 kind2-ts kind2 --timeout 120 --jobs 16 > $LR/log-chc-all.txt 2>&1; note "all-literature rc=$?"
