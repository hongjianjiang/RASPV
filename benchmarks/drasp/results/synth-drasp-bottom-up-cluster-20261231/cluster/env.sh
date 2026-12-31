# Everything of this run is in ~/cav27-drasp-bottom-up; the solvers of the paper's cluster runs (~/cav27) are only read.
set -u
cd "$HOME/cav27-drasp-bottom-up"
T=$HOME/cav27
export PATH="$T/venv/bin:$T/opt/z3/bin:$PATH"
export KIND2_BIN=$T/kind2/bin/kind2 ELDARICA_BIN=$T/eldarica/eld Z3_BIN=$T/opt/z3/bin/z3
export L=benchmarks/learning R=benchmarks/drasp/results/synth-drasp-bottom-up-cluster-20261231
export TMPDIR="/tmp/cav27db-$USER-${SLURM_JOB_ID:-$$}"
export JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$TMPDIR"
mkdir -p "$TMPDIR"
trap 'rm -rf "$TMPDIR"' EXIT
note() { echo "$(date -u +%FT%TZ) $(hostname) $*"; }
