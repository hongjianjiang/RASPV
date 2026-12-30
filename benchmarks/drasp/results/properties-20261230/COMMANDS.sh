#!/bin/sh
# The runs of this folder, from the root of the repository. First the pilot: run.py --route chc --timeout 60 -j 3 --sets classic
# UNTIL: no check starts after this local time.
W=benchmarks/drasp/results/properties-20261230; U=${1:-16:30}
run() { python3 $W/run.py --timeout 60 -j 3 --until $U "$@"; }
run --route chc --outcomes UNKNOWN
run --route chc --outcomes 'NOT PROVED' PROVED --relations empty universal
run --route chc --outcomes 'NOT PROVED' --relations subset superset
run --route kind2-ts --outcomes UNKNOWN --open
run --route chc --outcomes PROVED --relations subset superset
