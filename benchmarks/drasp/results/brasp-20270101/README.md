# The 1,456 translations of B-RASP programs, every length

`drasp_brasp.py --then eldarica z3`, 120 s for each solver, 1 and 2 January 2027. After three sizes of a family in a row
that no solver decides, the larger ones are NOT RUN.

- `kind2.jsonl`, `horn.jsonl`: the first pass. `*-overloaded.jsonl`: runs of it that were thrown away and repeated,
  because too many programs ran on the computer at the time. `sample.jsonl`: the sample of 100 before it.
- `kind2-second.jsonl`, `horn-second.jsonl`: a second try of the 75 programs that the first pass left open or did not run,
  one solver at a time; `load-second.txt` is the load of the computer during it.

| | first pass | with the second try |
|---|---|---|
| PROVED | 1,380 | 1,381 |
| REFUTED | 0 | 0 |
| open | 43 | 41 |
| not run | 32 | 33 |
| UNSUPPORTED (`eq__n-10`) | 1 | 1 |

The second try changed two verdicts: `y_depth__k-8000` is proved by Eldarica (its clauses are simplified to true before a
solver starts), and `marked_same__k-19` is now not run, since `k-16` ended in an error in the first pass and counts as
open now. Three more errors of the first pass, for programs with 16,000 to 64,000 selectors, became UNKNOWN. On `y_depth__no_two_a__k-600`
Eldarica ran out of memory; Z3, run afterwards, did not decide it.

The computer was not quiet in the second try: the load (`load-second.txt`, 8 threads) was above 10 in about half of the minutes from 21:30 to 23:20, and from 00:34 on
an Eldarica process of `two_var__monotone_past__sigma-128` that had not ended with its time limit ran beside the others. So
an open program may be decided with the same limits on a quiet computer.
