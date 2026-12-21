#!/usr/bin/env bash
# C-RASP verification families of 2026-12-18 (crasp_families.py): 10 families x 11 values of k
# (1..1024), routes kind2, kind2-ts, eldarica, z3, 300 s per check, one process (it shares the
# machine with the Expressivity synthesis runs of synth-20261218, so times are indicative).
set -u
cd "$HOME/work/cav27"
export KIND2_BIN="$HOME/work/cav27/kind2/bin/kind2"
python3 benchmarks/literature/crasp_families.py --out benchmarks/literature/results/families-20261218 --timeout 300
# Added after the first families: ratio (Q_k = {#a = k #b} ⊆ M_{k+1}, refuted against M_{2k+2}),
# run after the first invocation ends, into the same results file.
python3 benchmarks/literature/crasp_families.py --out benchmarks/literature/results/families-20261218 --timeout 300 \
  --families ratio-chain ratio-refute
