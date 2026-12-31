# D-RASP synthesis with the bottom-up learner on the cluster

`drasp synthesize --learner bottom-up --search` on the 75 languages and seeds 1 to 5, with the job script, limits, solvers and
training words of `../synth-drasp-search-all-20261230` (two-layer learner), which is the comparison. Jobs 55540110 (run 106, the
test job) and 55540209. The same runs on a Mac: `../synth-drasp-bottom-up-20261231`.

- `runs/`: one record per run; `programs/`: its last program; `sacct.txt`: Slurm's times; `VERSIONS`: code and solvers.
- `after/`: the checks on the 6 last programs that the loop left undecided. `chc` (Eldarica and Z3) counts; `kind2-ts` and
  `short-words` are only recorded.
- `summary.txt`: the output of `python3 summary.py --held-out`.
