#!/usr/bin/env bash
# Artifact smoke test (about 2 minutes): every component answers a question with a
# known verdict. Exits nonzero if an answer is unexpected.
#   bash artifact/smoke.sh                # the smoke test
#   bash artifact/smoke.sh --unit-tests   # only the unit tests of the command line (about 7 minutes)
set -u
cd "$(dirname "$0")/.."
if [ "${1:-}" = --unit-tests ]; then
  (cd cli && sbt -batch test) && python3 -m unittest discover -s tests && echo "unit tests passed"
  exit
fi
fail=0
expect() {  # expect VERDICT command...
  local want=$1; shift
  local got
  got=$("$@" 2> /dev/null | tail -1)
  # synthesize ends with "PROVED after N round(s); ..."
  if [ "$got" = "$want" ] || [[ "$got" == "$want after "* ]]; then echo "ok    $want  $*"; else echo "FAIL  want $want, got '$got'  $*"; fail=1; fi
}
E=brasp/examples/brasp
L=benchmarks/literature/programs
R=benchmarks/learning/reference
C=$R/classic
D=benchmarks/drasp
V=benchmarks/variants
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT

echo "== B-RASP routes (ABC, Aalta, NuSMV)"
for route in circuit one-variable aalta nusmv-bdd nusmv-circuit-bdd; do
  expect "REFUTED" ./raspv brasp verify empty $E/contains_ab.brasp --route $route
  expect "PROVED" ./raspv brasp verify subset $E/contains_aba.brasp $E/contains_ab.brasp --route $route
done
expect "REFUTED" ./raspv brasp verify equivalent $R/even-pairs.brasp \
  benchmarks/learning/results/brasp_balanced/programs/bal-big/even-pairs.brasp.s2.brasp

echo "== C-RASP (Kind2)"
expect "PROVED" ./raspv crasp verify subset $L/crasp/anbn.crasp $L/crasp/dyck-1.crasp
expect "PROVED" ./raspv crasp verify subset $L/crasp/dyck1-depth-2.crasp $L/crasp/dyck1-depth-3.crasp
expect "REFUTED" ./raspv crasp verify subset $L/crasp/dyck1-depth-3.crasp $L/crasp/dyck1-depth-2.crasp

echo "== C-RASP (Horn clauses: Eldarica, Z3)"
for route in eldarica z3; do
  expect "PROVED" ./raspv crasp verify subset $L/crasp/anbn.crasp $L/crasp/dyck-1.crasp --route $route
  expect "REFUTED" ./raspv crasp verify subset $L/crasp/dyck1-depth-3.crasp $L/crasp/dyck1-depth-2.crasp --route $route
done
expect "PROVED" ./raspv crasp verify subset $L/crasp/dyck1-depth-2.crasp $L/crasp/dyck1-depth-3.crasp --route chc
expect "REFUTED" ./raspv crasp verify subset $L/crasp/dyck1-depth-3.crasp $L/crasp/dyck1-depth-2.crasp --route kind2-ts

echo "== learning"
./raspv brasp learn --data benchmarks/literature/data/tomita-1/train.csv --alphabet a,b --out /tmp/t1.brasp \
  --seed 1 --iters 2000 --restarts 1 > /dev/null 2>&1
expect "PROVED" ./raspv brasp verify equivalent $L/brasp/tomita-1.brasp /tmp/t1.brasp --nonempty

echo "== D-RASP (translation, direct verification, sequences, compiler, learner)"
./raspv crasp translate $C/anbn.crasp --to drasp --json --out $T/anbn.json > /dev/null 2>&1
./raspv brasp translate $C/tomita-2.brasp --to drasp --json --out $T/tomita-2.json > /dev/null 2>&1
for route in kind2 eldarica z3; do
  expect "PROVED" ./raspv drasp verify equivalent $T/anbn.json $C/anbn.crasp --route $route
done
expect "PROVED" ./raspv drasp verify equivalent $T/tomita-2.json $C/tomita-2.brasp
expect "REFUTED" ./raspv drasp verify empty $T/anbn.json
expect "REFUTED" ./raspv drasp verify universal $T/anbn.json
expect "PROVED" ./raspv drasp verify outputs $D/sequences/dyck-labels-2.json $D/sequences/dyck-labels.crasp
expect "AGREES" ./raspv drasp compile $T/anbn.json --max-length 10 --out $T/anbn.npz
expect "PROVED" ./raspv drasp synthesize --data benchmarks/learning/classic/anbn/train.csv --alphabet a,b \
  --reference $D/references/classic/anbn.json --out $T/learned.json
# 1000000 (with b for 1 and a for 0) is in Tomita 7 = 0*1*0*1*, but the decompiled program rejects it.
expect "false" ./raspv drasp eval $D/decompiled/tomita-7.json baaaaaa

echo "== RASP, RASP-L, S-RASP, Transformer Programs"
expect "PROVED" ./raspv rasp verify equivalent $V/rasp/dyck-1.rasp $C/dyck-1.crasp
expect "PROVED" ./raspv rasp verify equivalent $V/rasp-l/dyck-1.py $C/dyck-1.crasp --route kind2
expect "REFUTED" ./raspv rasp verify equivalent $V/rasp-l/dyck-1-bug.py $C/dyck-1.crasp
expect "PROVED" ./raspv rasp verify equivalent $V/sequences/majority.rasp $V/sequences/majority.crasp --outputs sequence --route z3
expect "REFUTED" ./raspv rasp verify equivalent $V/sequences/majority.rasp $V/sequences/dyck-labels.crasp --outputs sequence --route z3
expect "PROVED" ./raspv rasp synthesize --dialect s-rasp --data benchmarks/learning/classic/dyck-1/train.csv --alphabet a,b \
  --reference $C/dyck-1.crasp --out $T/dyck-1.srasp
expect "PROVED" ./raspv rasp synthesize --dialect transformer-program --data benchmarks/learning/classic/anbn/train.csv \
  --alphabet a,b --reference $C/anbn.crasp --out $T/anbn.py

if [ -n "${TRACR_PYTHON:-}" ]; then
  echo "== Tracr"
  expect "AGREES" ./raspv crasp compile $C/a-before-b.crasp --backend tracr --max-length 6 --out $T/tracr.npz
fi

echo "== reference programs agree with the ground truth"
python3 benchmarks/literature/check.py tomita-4 dyck1-depth-2 anbn > /dev/null && echo "ok    check.py" \
  || { echo "FAIL  check.py"; fail=1; }

echo "== paper numbers from the recorded results"
if claims=$(python3 benchmarks/paper_claims.py 2>&1); then echo "ok    paper_claims.py: $(echo "$claims" | tail -1)"
else echo "FAIL  paper_claims.py:"; echo "$claims"; fail=1; fi

[ $fail = 0 ] && echo "smoke test passed" || echo "smoke test FAILED"
exit $fail
