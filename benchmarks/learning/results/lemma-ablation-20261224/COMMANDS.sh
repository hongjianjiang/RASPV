#!/usr/bin/env bash
# Ablation of the mined affine invariants of the Horn-clause encoding, 2026-12-24 (Table 1 of the 10-page
# paper, the C-RASP routes table). Ran on the MPI-INF Slurm cluster as job 54903704 (node cpu20-05, 80 CPUs,
# 10 checks at a time, each JVM sized for 8 CPUs) with lemma-ablation.sbatch next to this file and the
# environment of ../synth-20261222/cluster/env.sh; log in lemma-ablation-54903704.log.
# RASPV_CHC_LEMMAS=0 makes Chc.linearLemmas (Scala) and chc.linear_lemmas (Python) return no lemma.
#  families/{lemmas,nolemmas}/<family>.<route>/: crasp_families.py, 300 s, all four routes with the
#    invariants and the three Horn routes without. These replace the Mac run of families-20261218 in the
#    paper, so that both arms ran on the same machine.
#  ../crasp-round1-20261222/chc-nolemmas, ../synth-20261222/chc-nolemmas and
#    benchmarks/literature/results/learning-20261222/chc-all-nolemmas: the 639 checks of synthesis without
#    the invariants (verify_chc.py, 120 s); with them, they are the chc/ and chc-all/ folders of the rerun.
# Summary: python3 benchmarks/learning/lemma_ablation.py
set -u
cd "$HOME/cav27"
sbatch cluster/lemma-ablation.sbatch
