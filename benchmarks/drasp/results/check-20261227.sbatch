#!/bin/bash
# The check of the D-RASP translations in Sect. 5 of the paper (benchmarks/drasp/drasp_check.py) on the
# MPI-INF Slurm cluster (partition cpu, AMD EPYC 7662), on 32 cores of one node: every distinct B-RASP and
# C-RASP program of the artifact, 16 at a time and at most 30 minutes per program. Results:
# check-20261227.jsonl and the job log next to this file. Submitted from a clone of the repository at
# 21d3a49 with the D-RASP code, with the tools that the Table 1 rerun installed in ~/cav27 on the cluster
# (sbt; Java 21 on the nodes):
#   mkdir -p benchmarks/drasp/results && sbatch benchmarks/drasp/results/check-20261227.sbatch
#SBATCH -p cpu
#SBATCH -c 32
#SBATCH -N 1
#SBATCH --mem=96G
#SBATCH -t 04:00:00
#SBATCH -J cav27-drasp
#SBATCH -o benchmarks/drasp/results/check-20261227-%j.log
set -u
cd "$SLURM_SUBMIT_DIR"
export PATH="$HOME/cav27/opt/sbt/bin:$PATH"
export TMPDIR="/tmp/cav27-drasp-$USER-${SLURM_JOB_ID:-$$}"
export XDG_RUNTIME_DIR="$TMPDIR"  # sbt opens its server socket there; /run/user is missing on the nodes
mkdir -p "$TMPDIR"
trap 'rm -rf "$TMPDIR"' EXIT
note() { echo "$(date -u +%FT%TZ) $(hostname) $*"; }
note "start on $(nproc) CPUs at commit $(git rev-parse --short HEAD)"
java -version 2>&1 | head -1
./raspv build all > "$TMPDIR/build.log" 2>&1 || { tail -40 "$TMPDIR/build.log"; exit 1; }
note "build ok"
# A check runs two single-threaded JVMs, one after the other: the translation, then the evaluator.
export JAVA_TOOL_OPTIONS=-XX:ActiveProcessorCount=2
J=$(( $(nproc) / 2 )); [ "$J" -gt 64 ] && J=64
python3 benchmarks/drasp/drasp_check.py -j "$J" --timeout 1800 --out benchmarks/drasp/results/check-20261227.jsonl
note "check rc=$?"
