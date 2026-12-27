#!/bin/bash
# The Horn-clause checks of horn1.sbatch and horn3.sbatch again, on one node of our own (--exclusive),
# 32 checks at a time, about 8 cores per check, each JVM sized for 8 CPUs as on the Mac. On shared nodes
# with 2 cores per check, the same programs took 1.2-2.6 times as long as on the Mac and five verdicts
# flipped to UNKNOWN at 120 s; those first results are kept in cluster/horn-shared-nodes/.
#SBATCH -p cpu
#SBATCH --exclusive
#SBATCH -N 1
#SBATCH --mem=0
#SBATCH -t 03:00:00
#SBATCH -J cav27-horn-excl
#SBATCH -o /home/hongjian/cav27/cluster/logs/horn-excl-%j.log
source "$HOME/cav27/cluster/env.sh"
export JAVA_TOOL_OPTIONS=-XX:ActiveProcessorCount=8
J=32
X=cluster/horn-shared-nodes; mkdir -p $X/S $X/LR $X/R $X/A
[ -d $S/chc ] && mv $S/chc $S/log-chc.txt $X/S/
[ -d $LR/chc ] && mv $LR/chc $LR/chc-all $LR/witness_lengths.jsonl $LR/log-chc.txt $LR/log-chc-all.txt $LR/log-witness.txt $X/LR/
[ -d $R/chc ] && mv $R/chc $R/log-chc.txt $X/R/
[ -d $A/chc ] && mv $A/chc $A/log-chc.txt $X/A/
note "start on $(nproc) CPUs"
python3 $L/verify_chc.py --sweep $S --out $S/chc --routes eldarica z3 kind2-ts kind2 --jobs $J > $S/log-chc.txt 2>&1; note "sweep rc=$?"
python3 $L/verify_chc.py --literature $LR/learning.jsonl --out $LR/chc --jobs $J > $LR/log-chc.txt 2>&1; note "literature rc=$?"
python3 benchmarks/literature/witness_lengths.py --results $LR/learning.jsonl --chc $LR/chc/literature.jsonl \
  --out $LR/witness_lengths.jsonl > $LR/log-witness.txt 2>&1; note "witness rc=$?"
python3 $L/verify_chc.py --synth $R --out $R/chc --routes eldarica z3 kind2-ts kind2 --jobs $J > $R/log-chc.txt 2>&1; note "synth rc=$?"
python3 $L/verify_chc.py --synth $A --outcomes UNKNOWN --out $A/chc --jobs $J > $A/log-chc.txt 2>&1; note "ablation rc=$?"
python3 $L/verify_chc.py --literature $LR/learning.jsonl --all-literature --known $R/chc/synth.jsonl \
  --out $LR/chc-all --routes eldarica z3 kind2-ts kind2 --timeout 120 --jobs $J > $LR/log-chc-all.txt 2>&1; note "all-literature rc=$?"
