# D-RASP synthesis with the growing learner on the cluster

`drasp synthesize --learner growing --more-words 40 --search` on the 75 languages and seeds 1 to 5, with the job script, limits,
solvers and training words of `../synth-drasp-bottom-up-cluster-20261231` (the bottom-up learner), which is the comparison.
Slurm jobs 55578122 (run 106, the test job) and 55578159, 31 December 2026. The same runs on a Mac:
`../synth-drasp-growing-20261231/known75`.

- `runs/`: one record per run; `programs/`: its last program; `sacct.txt`: Slurm's times; `VERSIONS`: code and solvers.
- `after/`: the checks on the 13 last programs that the loop left undecided. `chc` (Eldarica and Z3) counts; `kind2-ts` and
  `short-words` are only recorded.
- `summary.txt`: totals before and after `after/`, and the differences from the Mac and from the bottom-up learner.
