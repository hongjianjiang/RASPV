#!/bin/bash
# Stage 2b (after round1.sbatch): the Horn-clause routes on the round-1 C-RASP programs and the
# shortest misclassified word of the refuted ones, as round1-horn in ../COMMANDS.sh.
#SBATCH -p cpu
#SBATCH -c 8
#SBATCH --mem=64G
#SBATCH -t 24:00:00
#SBATCH -J cav27-horn1
#SBATCH -o /home/hongjian/cav27/cluster/logs/horn1-%j.log
source "$HOME/cav27/cluster/env.sh"
note start
python3 $L/verify_chc.py --sweep $S --out $S/chc --routes eldarica z3 kind2-ts kind2 --jobs 4 > $S/log-chc.txt 2>&1; note "sweep rc=$?"
python3 $L/verify_chc.py --literature $LR/learning.jsonl --out $LR/chc --jobs 4 > $LR/log-chc.txt 2>&1; note "literature rc=$?"
python3 benchmarks/literature/witness_lengths.py --results $LR/learning.jsonl --chc $LR/chc/literature.jsonl \
  --out $LR/witness_lengths.jsonl > $LR/log-witness.txt 2>&1; note "witness rc=$?"
