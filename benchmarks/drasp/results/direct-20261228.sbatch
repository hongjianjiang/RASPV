#!/bin/bash
# Direct verification of D-RASP programs (benchmarks/drasp/drasp_direct.py) on the MPI-INF Slurm cluster
# (partition cpu, AMD EPYC 7662): each of the 1,764 C-RASP programs whose D-RASP translation agrees with
# RASPV's evaluator in check-20261227.jsonl is translated, and drasp verify checks the D-RASP program
# against the C-RASP program with Kind2 on Lustre, 120 s per check, without translating back. Four array
# tasks of 32 cores, a quarter of the list each (--shard K/4), 8 checks at a time. Build first
# (./raspv build all), then submit from the repository's top folder:
#   mkdir -p benchmarks/drasp/results/direct-20261228 && sbatch benchmarks/drasp/results/direct-20261228.sbatch
# and join the parts:
#   cat benchmarks/drasp/results/direct-20261228/shard-*.jsonl > benchmarks/drasp/results/direct-20261228.jsonl
#   python3 benchmarks/drasp/drasp_direct.py --out benchmarks/drasp/results/direct-20261228.jsonl --summarize-only
#SBATCH -p cpu
#SBATCH -c 32
#SBATCH -N 1
#SBATCH --mem=96G
#SBATCH -t 04:00:00
#SBATCH -J cav27-ddirect
#SBATCH --array=1-4
#SBATCH -o benchmarks/drasp/results/direct-20261228/job-%A_%a.log
set -u
cd "$SLURM_SUBMIT_DIR"
export KIND2_BIN="${KIND2_BIN:-$HOME/cav27/kind2/bin/kind2}"
export PATH="$HOME/cav27/opt/z3/bin:$PATH"  # Kind2's SMT solver; without one every answer is UNKNOWN
command -v z3 || { echo "no z3 on the path"; exit 1; }
export TMPDIR="/tmp/cav27-ddirect-$USER-${SLURM_JOB_ID:-$$}"
mkdir -p "$TMPDIR"
trap 'rm -rf "$TMPDIR"' EXIT
note() { echo "$(date -u +%FT%TZ) $(hostname) $*"; }
K=${SLURM_ARRAY_TASK_ID:-1}
note "shard $K/4 on $(nproc) CPUs at commit $(git rev-parse --short HEAD)"
# A check runs single-threaded JVMs (translation, then the encoding) and one Kind2.
export JAVA_TOOL_OPTIONS=-XX:ActiveProcessorCount=2
python3 benchmarks/drasp/drasp_direct.py -j 8 --timeout 120 --shard "$K/4" \
  --out "benchmarks/drasp/results/direct-20261228/shard-$K.jsonl"
note "direct rc=$?"
