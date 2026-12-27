#!/bin/bash
# Ablation of the mined affine invariants (Chc.linearLemmas / chc.linear_lemmas), 2026-12-24.
# RASPV_CHC_LEMMAS=0 makes both implementations add no mined lemma to the Horn clauses; nothing else changes.
# As cluster/horn-excl.sbatch of synth-20261222, 8 CPUs per check (80 CPUs, 10 checks at a time; no whole
# node was free on 2026-12-24), each JVM sized for 8 CPUs.
#  (1) C-RASP families (crasp_families.py, 300 s): all four routes with the lemmas and the three Horn routes
#      without, one process per (family, route, arm), into families/{lemmas,nolemmas}/<family>.<route>/.
#  (2) The 639 synthesis checks of Sect. 4 (as horn-excl.sbatch, 120 s), the three Horn routes without
#      the lemmas, into */chc-nolemmas/. The runs with the lemmas are the chc/ folders of the rerun.
#SBATCH -p cpu
#SBATCH -c 80
#SBATCH -N 1
#SBATCH --mem=320G
#SBATCH -t 08:00:00
#SBATCH -J cav27-lemma-ablation
#SBATCH -o /home/hongjian/cav27/cluster/logs/lemma-ablation-%j.log
source "$HOME/cav27/cluster/env.sh"
export JAVA_TOOL_OPTIONS=-XX:ActiveProcessorCount=8
J=10
O=$L/results/lemma-ablation-20261224
mkdir -p $O/families
note "start on $(nproc) CPUs"
./raspv crasp verify --help > /dev/null 2>&1; note "build rc=$?"   # rebuild the jar once, before the parallel runs
FAMILIES="dyck-chain dyck-refute thr-chain thr-refute mod-chain mod-refute run-chain run-refute slack-chain slack-refute ratio-chain ratio-refute"
{
  for f in $FAMILIES; do
    for r in kind2 kind2-ts eldarica z3; do echo "1 $f $r"; done
    for r in kind2-ts eldarica z3; do echo "0 $f $r"; done
  done
} > $O/families/JOBS
fam() {
  local arm=lemmas; [ "$1" = 0 ] && arm=nolemmas
  RASPV_CHC_LEMMAS=$1 python3 benchmarks/literature/crasp_families.py --out $O/families/$arm/$2.$3 \
    --families $2 --routes $3 --timeout 300 > $O/families/$arm.$2.$3.log 2>&1
}
export -f fam; export O
xargs -P $J -L 1 bash -c 'fam "$@"' _ < $O/families/JOBS; note "families rc=$?"
export RASPV_CHC_LEMMAS=0
H="--routes eldarica z3 kind2-ts --jobs $J"
python3 $L/verify_chc.py --sweep $S --out $S/chc-nolemmas $H > $O/log-sweep.txt 2>&1; note "sweep rc=$?"
python3 $L/verify_chc.py --synth $R --out $R/chc-nolemmas $H > $O/log-synth.txt 2>&1; note "synth rc=$?"
python3 $L/verify_chc.py --literature $LR/learning.jsonl --all-literature --known $R/chc-nolemmas/synth.jsonl \
  --out $LR/chc-all-nolemmas $H --timeout 120 > $O/log-all-literature.txt 2>&1; note "all-literature rc=$?"
note done
