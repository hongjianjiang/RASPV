# RASP, RASP-L and S-RASP learned with the extended search, seed 1

`rasp synthesize --learner growing` (up to 40 further wrong words per round) with the protocol of
`../learn-seeds1-5-20261230`: 300 words, 10 rounds, 20 minutes per run, 120 s per check, comparison of all words of up
to 12 letters after an unanswered check. One seed, on a Mac with two runs at a time, 31 December 2026 and 1 January 2027.

- `known-growing/`: the 75 languages with a C-RASP reference. The old search on them is recorded in
  `../learn-seeds1-5-20261230` (cluster) and `benchmarks/learning/results/synth-variants-20261230/seed1` (Mac).
- `new-growing/`, `new-bottom-up/`: the 44 languages of `benchmarks/random_languages`, with the new and the old search.
  Nothing was tuned on them.
- `run.py` runs them, `sum.py` writes `summary.txt`, `logs/` has the times, `VERSIONS` the code.

Proved for words of every length, seed 1:

| | 75 known, old (cluster) | 75 known, new (Mac) | 44 new, old (Mac) | 44 new, new (Mac) |
| --- | --- | --- | --- | --- |
| RASP | 59 | 72 | 26 | 36 |
| RASP-L | 60 | 73 | 26 | 35 |
| S-RASP | 60 | 72 | 24 | 37 |
| C-RASP by this search | - | 73 | 26 | 36 |

- Lost against the old record: S-RASP on dyck1-depth-3 only. The old search is undecided there on the Mac too; the cluster
  proved its second program in 62 s, and the Mac gives no answer on that round within 120 s.
- Undecided runs agree with the reference on all words of up to 12 letters, which is no proof.
- C-RASP by this search (`crasp-search`) is not the C-RASP learner of the paper. That one proves 46 of the 75 with seed 1
  (`benchmarks/learning/results/synth-20261222`, after the later Eldarica and Z3 checks), but with simulated annealing, one
  counterexample per round, no trial of short words, Kind2 in the loop, and on the cluster. The two numbers do not
  isolate the learner; `../learn-growing-cluster/cluster/crasp.sbatch` is prepared for that.
