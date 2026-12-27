# Environment of the Table 1 rerun on the MPI-INF Slurm cluster (partition cpu, AMD EPYC 7662 nodes).
# Sourced by the *.sbatch scripts next to this file. Tools as on the Mac: ABC bde1659, Kind2 v3.0.0,
# Eldarica 2.1 (the Mac's jar), Z3 4.17.0 (built from 51ae6eec as artifact/Dockerfile; cluster/z3.sbatch).
set -u
cd "$HOME/cav27"
export PATH="$HOME/cav27/opt/sbt/bin:$HOME/cav27/opt/z3/bin:$PATH"
# python3 = a venv over the system Python 3.13 with lark 1.3.1, which the Python Horn-clause translation
# (cli/rasp.py, used by verify_chc.py) needs; created 2026-12-23 after the first Horn checks all failed on it.
export PATH="$HOME/cav27/venv/bin:$PATH"
export ABC_BIN="$HOME/cav27/abc/abc" KIND2_BIN="$HOME/cav27/kind2/bin/kind2"
export ELDARICA_BIN="$HOME/cav27/eldarica/eld" Z3_BIN="$HOME/cav27/opt/z3/bin/z3"
export L=benchmarks/learning
export R=$L/results/synth-20261222 A=$L/results/ablation-reseed-20261222
export S=$L/results/crasp-round1-20261222 LR=benchmarks/literature/results/learning-20261222
export TMPDIR="/tmp/cav27-$USER-${SLURM_JOB_ID:-$$}"
export XDG_RUNTIME_DIR="$TMPDIR"  # sbt opens its server socket there; /run/user is missing on the nodes
mkdir -p "$TMPDIR" "$R/logs" "$A/logs" "$S" "$LR"
trap 'rm -rf "$TMPDIR"' EXIT
EXPRESSIVITY_C="aaaa-star abab-star abcde-plus abd-bc anbncndn dwyer-absence dwyer-bounded-existence-2
  dwyer-existence dwyer-precedence dwyer-universality dyck1-depth-1 dyck1-depth-12 dyck1-depth-2 dyck1-depth-3
  dyck1-depth-4 factor-aba factor-abba shuffle-2 subseq-ab subseq-abc subseq-abcd"
SUBREGULAR_C="cnt-a-eq-2b cnt-a-eq-b-plus-c cnt-a-le-b-le-2a cnt-ab-gt-ba cnt-prefix-a-ge-b cosl-ab-or-ba
  cosl-abc cosp-ab-or-cb cosp-aba lt-aa-xor-bb lt-ab-iff-ba lt-ab-not-ba lt-aba-not-bab lt-begin-ab-end-ba
  ltt-one-ab ltt-three-a ltt-two-ab ltt-two-aba mix-ab-then-c mod-even-len-end-a mod-len-3 mod-odd-pos-a
  pt-ab-iff-ba pt-ab-not-ba pt-ab-xor-cb pt-abc-not-cba sl-begin-a-no-bb sl-no-aa-bb sl-no-aab-bba sl-no-ab
  sl-no-aba-end-b sl-no-abab sl-no-abc sp-no-aa sp-no-ab sp-no-aba sp-no-abab sp-no-abc"
note() { echo "$(date -u +%FT%TZ) $(hostname) $*"; }
