# Everything of this run is in ~/cav27-variants-growing; the solvers of the paper's cluster runs (~/cav27) are only read.
set -u
cd "$HOME/cav27-variants-growing"
T=$HOME/cav27
export PATH="$T/venv/bin:$T/opt/z3/bin:$PATH"
export KIND2_BIN=$T/kind2/bin/kind2 ELDARICA_BIN=$T/eldarica/eld Z3_BIN=$T/opt/z3/bin/z3
export L=benchmarks/learning W=benchmarks/variants/results/learn-growing-cluster
export TMPDIR="/tmp/cav27vg-$USER-${SLURM_JOB_ID:-$$}"
mkdir -p "$TMPDIR"
trap 'rm -rf "$TMPDIR"' EXIT
note() { echo "$(date -u +%FT%TZ) $(hostname) $*"; }
