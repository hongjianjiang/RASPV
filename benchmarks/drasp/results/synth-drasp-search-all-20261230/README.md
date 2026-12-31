D-RASP synthesis with the short-word search (`drasp synthesize --search`) on the 75 languages and seeds 1 to 5 of
`benchmarks/learning/results/synth-drasp-only-20261229`, with the same protocol otherwise; the comparison is with
that run, which asks Kind2 alone in the loop. `cluster/synth.sbatch` ran from a copy of the repository
(jobs 55500731 and 55501396); commit and solver versions are in `VERSIONS`.

- `runs/`: one record per run; `programs/`: its last program; `sacct.txt`: Slurm's times.
- `after/`: the checks on the 18 last programs that the loop left undecided. `chc` (Eldarica and Z3) counts;
  `kind2-ts` and `short-words` (the 5 s search of `drasp verify`) are only recorded.
- `summary.txt`: the output of `python3 summary.py --held-out` (about 10 minutes).
