# D-RASP synthesis with the bottom-up learner

`drasp synthesize --learner bottom-up --search`: the bottom-up search of `rasp synthesize` on the facts that D-RASP can
compute, instead of simulated annealing over a two-layer template. Protocol of `../synth-drasp-shortwords-20261230`
(setting `search`): 300 training words, 10 rounds, 20 minutes per run, 120 s per check, D-RASP references. Run on a Mac on
31 December 2026, two runs at a time at low priority.

- `run.py classic`: 12 languages, seeds 1-5. `run.py others`: the 63 other languages, seed 1; with `--seeds 2 3 4 5` the
  other seeds. Logs: `run-*.log`.
- `runs/`, `programs/`: records and last programs. `VERSIONS`, `changes.diff`: the code, not committed when it ran.
- `summary.py --held-out` writes `summary.txt`. The two-layer runs of the 63 languages come from the cluster, so only their
  verdicts compare, not their times. Verdicts are those at the end of the loop, without Eldarica and Z3.
- The bottom-up search was developed on the Classic languages (for the other dialects), so the 63 others are the fairer test.
- `summary-seed1.txt`: the summary before seeds 2-5 ran. `after.txt`: other solvers and a limit of 600 s on the five programs that
  the loop left undecided; not counted in the summary.
- `translated/`: one program per language that an earlier test made from the recorded RASP, RASP-L and S-RASP programs of
  `benchmarks/variants/results/learn-seeds1-5-20261230` through C-RASP, with recursion of the form "x held before" rewritten
  as a count (`rewrite.py`), and the verdicts of `drasp verify equivalent` (`VERDICTS`: 58 of 60 proved).
- `by-hand/`: three programs of the two-layer shape for languages that the two-layer learner did not solve.
