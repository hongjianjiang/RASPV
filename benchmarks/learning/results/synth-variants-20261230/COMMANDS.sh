#!/usr/bin/env bash
# raspv rasp synthesize on the languages with a C-RASP reference (JOBS: set dialect language): the protocol of
# ../synth-20261222 (300 first training words, 10 rounds, 20 minutes per run, 120 s per check), with the
# learner of cli/src/main/scala/raspv/variants/Synthesis.scala. The Horn-clause route checks the programs;
# after an UNKNOWN, all words of up to 12 letters are compared (no_difference_up_to in a record: no proof).
#   bash COMMANDS.sh SET [SEEDS [JOBS_AT_A_TIME]]     e.g. bash COMMANDS.sh classic 1 3
set -u
cd "$(dirname "$0")/../../../.."
export L=benchmarks/learning R=benchmarks/learning/results/synth-variants-20261230 SEEDS=${2:-1}
export KIND2_BIN="${KIND2_BIN:-$PWD/kind2/bin/kind2}"
job() {
  local F=$R/seed$(echo $SEEDS | tr ' ' '-')/$1.$2.$3.jsonl data
  [ -s "$F" ] && [ "$(wc -l < "$F")" -ge "$(echo $SEEDS | wc -w)" ] && return 0
  mkdir -p "$(dirname "$F")"; rm -f "$F"
  case $1 in
    flare|classic) data=(--data $L/$1) ;;
    *) data=(--data benchmarks/literature/data --references benchmarks/literature/programs) ;;
  esac
  python3 $L/run_synthesize.py "${data[@]}" --languages "$3" --learners "$2" --seeds $SEEDS --rounds 10 \
    --timeout 1200 --verify-timeout 120 --variant-max-length 12 --results "$F" 2>&1 | cut -c1-300
}
export -f job
./raspv rasp --help > /dev/null || exit 1   # builds once, before the parallel jobs
grep "^$1 " $R/JOBS | xargs -P "${3:-3}" -L 1 bash -c 'job "$@"' _
