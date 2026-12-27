#!/bin/bash
# After the runs, the untimed analyses of the rerun: the shortest misclassified word of every refuted
# round-1 program of FLaRe and Classic, the compile check of all learned round-1 C-RASP programs, and the
# circuit sizes of the B-RASP cross-check pairs (encoding_sizes.py pairs and leftmost; needs the brasp jar).
#SBATCH -p cpu
#SBATCH -c 8
#SBATCH --mem=64G
#SBATCH -t 24:00:00
#SBATCH -J cav27-extras
#SBATCH -o /home/hongjian/cav27/cluster/logs/extras-%j.log
source "$HOME/cav27/cluster/env.sh"
note start
python3 $L/shortest_errors.py --brasp-sweep $L/results/full-20261127 --crasp-sweep $S \
  --out $L/results/shortest-errors-20261222.jsonl > $L/results/shortest-errors-20261222.log 2>&1; note "shortest rc=$?"
python3 $L/compile_check.py --out $L/results/compile-check-20261222.jsonl --jobs 4 > $L/results/compile-check-20261222.log 2>&1
python3 $L/compile_check.py --out $L/results/compile-check-20261222.jsonl --jobs 4 --check-length 4 >> $L/results/compile-check-20261222.log 2>&1
note "compile rc=$?"; tail -1 $L/results/compile-check-20261222.log
(cd brasp && sbt -batch -no-colors assembly > $TMPDIR/assembly.log 2>&1) || { tail -20 $TMPDIR/assembly.log; exit 1; }
python3 benchmarks/encoding_sizes.py pairs --lanes 4 > $L/results/encoding-sizes-20261222-pairs.log 2>&1; note "pairs rc=$?"
python3 benchmarks/encoding_sizes.py leftmost --lanes 4 >> $L/results/encoding-sizes-20261222-pairs.log 2>&1; note "leftmost rc=$?"
