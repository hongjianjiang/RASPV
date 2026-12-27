#!/bin/bash
# Third run of the D-RASP check (benchmarks/drasp/drasp_check.py), on the same cluster, partition and node
# type as check-20261227.sbatch. In the second run (check-20261227-rerun.sbatch), the full check of the
# largest instance, two_var__monotone_past__sigma-256, took more than 30 minutes, and the shorter check
# followed. Since then the D-RASP translation collects the references of an operator in linear time, and the
# B-RASP evaluator and the D-RASP interpreter merge chains of conjunctions and disjunctions before they
# evaluate them, and the interpreter keeps the scores of an attention select by the digits of the query and
# key codes (the same answers). With --retry-timeouts, drasp_check.py checks again every program whose full
# check took too long, at most 30 minutes each, and adds the records to check-20261227.jsonl (the summary
# uses the last record of every program). Submitted from the clone of the first run, with the new code:
#   sbatch benchmarks/drasp/results/check-20261227-rerun2.sbatch
#SBATCH -p cpu
#SBATCH -c 32
#SBATCH -N 1
#SBATCH --mem=96G
#SBATCH -t 04:00:00
#SBATCH -J cav27-drasp-rerun2
#SBATCH -o benchmarks/drasp/results/check-20261227-rerun2-%j.log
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
