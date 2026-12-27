#!/bin/bash
# Second run of the D-RASP check (benchmarks/drasp/drasp_check.py), on the same cluster, partition and node
# type as check-20261227.sbatch, with two changes since the first run: a program of more than 8,000 bytes
# with 30 or more letters, for which the shorter check would see only the empty word, now gets the full check,
# and the B-RASP evaluator is faster (the same answers). drasp_check.py checks again the 15 programs whose
# recorded check differs from the one they get now and, with --retry-timeouts, the two whose check timed out,
# all at once and at most 30 minutes each, and adds their records to check-20261227.jsonl (the summary uses
# the last record of every program). Submitted from the clone of the first run, with the new code:
#   sbatch benchmarks/drasp/results/check-20261227-rerun.sbatch
#SBATCH -p cpu
#SBATCH -c 32
#SBATCH -N 1
#SBATCH --mem=96G
#SBATCH -t 04:00:00
#SBATCH -J cav27-drasp-rerun
#SBATCH -o benchmarks/drasp/results/check-20261227-rerun-%j.log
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
python3 benchmarks/drasp/drasp_check.py -j "$J" --timeout 1800 --retry-timeouts \
  --out benchmarks/drasp/results/check-20261227.jsonl
note "check rc=$?"
