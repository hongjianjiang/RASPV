#!/usr/bin/env bash
# NOT RUN ON THE MAC. The Mac stayed busy with OctoPAs, so on 2026-12-23 these stages ran on the
# MPI-INF Slurm cluster instead (partition cpu, AMD EPYC 7662, 2 cores and 16 GB per synthesis run),
# with the same commands and tool versions: see cluster/ (env.sh, setup.sh, *.sbatch, JOBIDS). The
# only differences: one Slurm task per JOBS line instead of three at a time, round 1 of Expressivity
# and Subregular and the Horn checks 4 at a time, and per-task logs in logs/ instead of log-<learner>.txt.
# cluster/check.sbatch first reran B-RASP round 1 of Classic a-before-b, seed 1: same program and the
# same 3210 evaluations as full-20261127.
# The Horn-clause checks of stages (2) and (3) ran twice there. On shared nodes with 2 cores per check
# (horn1.sbatch, horn3.sbatch), the programs also checked on the Mac took 1.2-2.6 times as long and five
# verdicts became UNKNOWN at 120 s; those results are in cluster/horn-shared-nodes/ on the cluster. The
# chc/ folders here come from cluster/horn-excl.sbatch: one node of its own, 32 checks at a time and each
# JVM sized for 8 CPUs, as on the Mac. (A first attempt without lark, which cli/rasp.py needs, gave
# ERROR on every check.)
# Runs of 2026-12-22: Table 1 and Fig. 2c of the paper again, after seeds-2026-12-22.patch (synthesis
# rounds learn with seeds 1,000,003 apart and the C-RASP learner's restarts are 1,009 apart, so no two
# searches of an experiment share a seed) and with the C-RASP references for FLaRe's majority, even-pairs
# and repeat-01 (benchmarks/learning/reference/*.crasp). Replaces synth-20261128, synth-20261209,
# synth-20261218, synth-20261220, the four ablation-reseed-2026120{8,9}/-2026122{18,20} directories,
# nopast-20261203 and the C-RASP records of benchmarks/literature/results/learning-2026121{8,20}.
#
# (1) Synthesis on all four sets, both learners, with counterexamples (this directory) and with restarts
#     only (../ablation-reseed-20261222): 300 training words, seeds 1-5, up to 10 rounds, default budget
#     (20,000 x 5), 20 minutes per run (--timeout 1200), 120 s per check (--verify-timeout 120). B-RASP
#     checks on Expressivity and Subregular ignore the empty word (--nonempty), as before. One job per
#     (arm, set, learner, language), listed in JOBS longest first by the recorded runs; three at a time.
#     FLaRe and Classic B-RASP had 4 hours per run and 600 s per check in synth-20261128 and
#     ablation-reseed-20261208; no run there took more than 187 s.
# (2) Next to it, one process: round 1 of the C-RASP learner on all four sets, seeds 1-5, 120 s per
#     check (FLaRe and Classic: run_flare.py as in nopast-20261203, which had 600 s per check, into
#     ../crasp-round1-20261222; Expressivity and Subregular: run_learning.py as in learning-2026121{8,20},
#     into benchmarks/literature/results/learning-20261222), then the Horn-clause routes on these programs
#     and the shortest misclassified word of the refuted ones. Round 1 of B-RASP is unchanged (brasp learn
#     keeps its seed), so full-20261127 and the B-RASP records of learning-2026121{8,20} stay.
# (3) Then the Horn-clause routes on the final C-RASP programs of both arms, and all four C-RASP routes on
#     every round-1 C-RASP program of Expressivity and Subregular (as crosscheck-20261221).
#
# Waits until no Docker container runs: the OctoPAs library benchmark (container octopas-cav27-lib) was
# running when this script was written, and both experiments are timed.
# Stages run one after the other; a finished stage is skipped when the script is started again.
#   nohup caffeinate -is bash benchmarks/learning/results/synth-20261222/COMMANDS.sh \
#     >> benchmarks/learning/results/synth-20261222/log-all.txt 2>&1 &
set -u
cd "$HOME/work/cav27"
export ABC_BIN="$HOME/work/cav27/abc/abc" KIND2_BIN="$HOME/work/cav27/kind2/bin/kind2"
export L=benchmarks/learning
export R=$L/results/synth-20261222
export A=$L/results/ablation-reseed-20261222
S=$L/results/crasp-round1-20261222
LR=benchmarks/literature/results/learning-20261222
mkdir -p "$R" "$A" "$S" "$LR"
touch $R/STAGES
stamp() { date -u +"$1 %Y-%m-%dT%H:%M:%SZ" >> $R/STAGES; }
finished() { grep -q "^$1 " $R/STAGES; }

if ! finished start; then
  # A docker ps that does not answer within 120 s counts as busy too.
  while ids=$(timeout 120 docker ps -q 2>/dev/null); rc=$?; [ $rc -eq 124 ] || [ -n "$ids" ]; do sleep 300; done
  stamp start
fi
# Build once up front: parallel jobs would otherwise race to rebuild after a source change.
./raspv build brasp && ./raspv build crasp || { stamp build-failed; exit 1; }

EXPRESSIVITY_C="aaaa-star abab-star abcde-plus abd-bc anbncndn dwyer-absence dwyer-bounded-existence-2
  dwyer-existence dwyer-precedence dwyer-universality dyck1-depth-1 dyck1-depth-12 dyck1-depth-2 dyck1-depth-3
  dyck1-depth-4 factor-aba factor-abba shuffle-2 subseq-ab subseq-abc subseq-abcd"
SUBREGULAR_C="cnt-a-eq-2b cnt-a-eq-b-plus-c cnt-a-le-b-le-2a cnt-ab-gt-ba cnt-prefix-a-ge-b cosl-ab-or-ba
  cosl-abc cosp-ab-or-cb cosp-aba lt-aa-xor-bb lt-ab-iff-ba lt-ab-not-ba lt-aba-not-bab lt-begin-ab-end-ba
  ltt-one-ab ltt-three-a ltt-two-ab ltt-two-aba mix-ab-then-c mod-even-len-end-a mod-len-3 mod-odd-pos-a
  pt-ab-iff-ba pt-ab-not-ba pt-ab-xor-cb pt-abc-not-cba sl-begin-a-no-bb sl-no-aa-bb sl-no-aab-bba sl-no-ab
  sl-no-aba-end-b sl-no-abab sl-no-abc sp-no-aa sp-no-ab sp-no-aba sp-no-abab sp-no-abc"

# --- stage 1: synthesis, both arms (JOBS lines: arm set learner language) -----------------------------
synthesis_job() {
  local D=$R extra=() data
  if [ "$1" = seed ]; then D=$A; extra=(--no-counterexamples); fi
  local F=$D/$2.$3.$4.jsonl
  [ -f "$F" ] && [ "$(wc -l < "$F")" -ge 5 ] && return 0  # finished (language, learner): skip
  rm -f "$F"
  case $2 in
    flare|classic) data=(--data $L/$2) ;;
    *) data=(--data benchmarks/literature/data --references benchmarks/literature/programs --nonempty) ;;
  esac
  python3 $L/run_synthesize.py "${data[@]}" --languages "$4" --learners "$3" --seeds 1 2 3 4 5 \
    --rounds 10 --timeout 1200 --verify-timeout 120 ${extra[@]+"${extra[@]}"} --results "$F" >> $D/log-$3.txt 2>&1
}
export -f synthesis_job
synthesis() {
  xargs -P 3 -L 1 bash -c 'synthesis_job "$@"' _ < $R/JOBS
  stamp synthesis-done
}

# --- stage 2: round 1 of the C-RASP learner, its Horn-clause checks and shortest errors -----------------
round1() {
  local suite
  for suite in flare classic; do
    if ! finished round1-$suite; then
      rm -f $S/$suite.jsonl
      python3 $L/run_flare.py --data $L/$suite --learners crasp --seeds 1 2 3 4 5 --verify --verify-timeout 120 \
        --timeout 7200 --tag crasp-round1-20261222 --programs $S/programs --results $S/$suite.jsonl \
        > $S/log-$suite.txt 2>&1
      stamp round1-$suite
    fi
  done
  if ! finished round1-literature; then  # run_learning.py resumes from its own records
    python3 benchmarks/literature/run_learning.py --jobs 1 --learners crasp --seeds 1 2 3 4 5 --verify-timeout 120 \
      --languages $EXPRESSIVITY_C $SUBREGULAR_C --results $LR/learning.jsonl --programs $LR/programs --work $LR/work \
      >> $LR/log.txt 2>&1
    stamp round1-literature
  fi
  if ! finished round1-horn; then
    python3 $L/verify_chc.py --sweep $S --out $S/chc --routes eldarica z3 kind2-ts kind2 --jobs 1 > $S/log-chc.txt 2>&1
    python3 $L/verify_chc.py --literature $LR/learning.jsonl --out $LR/chc --jobs 1 > $LR/log-chc.txt 2>&1
    python3 benchmarks/literature/witness_lengths.py --results $LR/learning.jsonl --chc $LR/chc/literature.jsonl \
      --out $LR/witness_lengths.jsonl > $LR/log-witness.txt 2>&1
    stamp round1-horn
  fi
}

if ! finished synthesis-done || ! finished round1-horn; then
  if ! finished synthesis-done; then synthesis & fi
  round1
  wait
fi

# --- stage 3: Horn-clause routes on the final C-RASP programs; all routes on round 1 of the literature ---
if ! finished horn-done; then
  python3 $L/verify_chc.py --synth $R --out $R/chc --routes eldarica z3 kind2-ts kind2 > $R/log-chc.txt 2>&1
  python3 $L/verify_chc.py --synth $A --outcomes UNKNOWN --out $A/chc > $A/log-chc.txt 2>&1
  python3 $L/verify_chc.py --literature $LR/learning.jsonl --all-literature --known $R/chc/synth.jsonl \
    --out $LR/chc-all --routes eldarica z3 kind2-ts kind2 --timeout 120 --jobs 2 > $LR/log-chc-all.txt 2>&1
  stamp horn-done
fi
stamp all-done
