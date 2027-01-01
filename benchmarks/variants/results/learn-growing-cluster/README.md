# Five seeds of the extended search on the cluster: PREPARED, NOT RUN

- `JOBS` with `cluster/synth.sbatch`: 489 tasks of five seeds (2,445 runs). Lines 1-225: the new search on the 75 known languages
  in RASP, RASP-L and S-RASP (1,125 runs; the old search is in `../learn-seeds1-5-20261230`). Lines 226-357: the old search on
  the 44 languages of `benchmarks/random_languages` (660 runs); lines 358-489: the new search on them (660 runs).
- `JOBS-crasp` with `cluster/crasp.sbatch` and then `cluster/crasp-after.sbatch`: optional, 75 tasks (375 runs). The loop of L_C in the
  paper (`benchmarks/learning/results/synth-20261222`) with the extended search instead of annealing: Kind2 in the loop, 120 s;
  one counterexample per round; no trial of short words; afterwards Eldarica and Z3 on undecided last programs.
  Remaining differences: Kind2 gets the two programs in the other order, so that its counterexamples can differ; and after an
  unanswered check the search avoids that program, where annealing takes a new seed.

Before submitting: a copy of the commit in `~/cav27-variants-growing` with `logs/`, the built jar, and the git-ignored data of
`benchmarks/learning/{classic,flare}`, `benchmarks/literature/data` and `benchmarks/random_languages/data`; then one test task.

    sbatch --array=1-489%100 $W/cluster/synth.sbatch
    sbatch --array=1-75 $W/cluster/crasp.sbatch
    sbatch --dependency=afterany:JOB $W/cluster/crasp-after.sbatch
