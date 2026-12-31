#!/bin/bash
# D-RASP synthesis by the growing learner, 40 further wrong words per round, with the short-word search (drasp synthesize --search, 100,000 letters per candidate) on the 75
# languages and seeds 1-5 of benchmarks/learning/results/synth-drasp-only-20261229, otherwise with its protocol: 300
# training words, up to 10 rounds, 20,000 iterations x 5 restarts, 20 minutes per run, 120 s per check, D-RASP
# references. One array task per line of ../JOBS (set language seed); then after.py on what is undecided.
#SBATCH -p cpu
#SBATCH -c 2
#SBATCH --mem=16G
#SBATCH -t 01:00:00
#SBATCH -J cav27-dgrow
#SBATCH -o logs/%A_%a.log
source "$HOME/cav27-drasp-growing/benchmarks/drasp/results/synth-drasp-growing-cluster/cluster/env.sh"
set -- $(sed -n "${SLURM_ARRAY_TASK_ID}p" $R/JOBS)
F=$R/runs/$1.$2.s$3.jsonl; P=$R/programs/$2.drasp.s$3.json; A=$R/after/$1.$2.s$3.jsonl
mkdir -p $R/runs $R/programs $R/after
rm -f "$F" "$A"
case $1 in
  flare|classic) data=(--data $L/$1) ;;
  *) data=(--data benchmarks/literature/data --references benchmarks/literature/programs) ;;
esac
note "start $*"
python3 $L/run_synthesize.py "${data[@]}" --drasp-references benchmarks/drasp/references/$1 --languages "$2" \
  --learners drasp --seeds "$3" --rounds 10 --timeout 1200 --verify-timeout 120 --drasp-search --drasp-learner growing --drasp-more-words 40 \
  --results "$F" --programs $R/programs 2>&1 | cut -c1-400
note "after"
python3 $R/cluster/after.py "$F" "$P" "$A"; rc=$?
note "end rc=$rc lines=$(cat "$F" 2>/dev/null | wc -l) after=$(cat "$A" 2>/dev/null | wc -l)"; exit $rc
