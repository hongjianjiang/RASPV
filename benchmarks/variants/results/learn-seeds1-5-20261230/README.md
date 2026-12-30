# Learning RASP, RASP-L and S-RASP programs, five seeds

`rasp synthesize` on the 75 languages with a C-RASP reference, 3 dialects, seeds 1-5 (1,125 runs), with the
protocol of `benchmarks/learning/results/synth-variants-20261230`: 300 words, 10 rounds, 20 minutes per run,
120 s per check. Run on the MPI-INF cluster on 30 December 2026: Slurm job 55463949, one task per line of `JOBS`,
2 cores and 16 GB each, 10.9 core-hours in total.

- `cluster/`: job script and environment. `VERSIONS`: commit, SHA-256 of the jars, solver versions. `sacct.txt`: accounting.
- `runs/`: records and learned programs. `logs/`: job logs.
- `test/`: the test task before the run (Classic, RASP, anbn, seed 1; job 55463864). Job 55463727 was a first
  attempt with an empty jar and has no valid result; only its log is kept.
- `table.py` writes `TABLE.md`. `heldout.py` scores the proved programs on the held-out words (`heldout.json`, `heldout.log`).

"Proved" means proved equivalent to the reference for words of every length. "Unknown" runs agree with the
reference on all words of up to 12 letters, which is not a proof. "Refuted" means that round 10 still gave a counterexample.
