# Exporting programs to D-RASP

D-RASP is the language into which Huang, Bakalova, Bhattamishra, Merrill and Hahn
decompile trained transformers ("Discovering Interpretable Algorithms by Decompiling
Transformers to RASP", ICML 2026, arXiv:2602.08857). RASPV translates B-RASP and
C-RASP programs into D-RASP and checks every translation with its own exact D-RASP
interpreter:

    ./raspv crasp translate crasp/examples/dyck.crasp --to drasp
    ./raspv brasp translate PROGRAM.brasp --to drasp --out program.json
    ./raspv drasp eval program.json "abab" --precision 1

`translate --to drasp` prints the D-RASP program and compares the interpreter with
RASPV's B-RASP or C-RASP evaluator on every word up to length 8 (`--check-length`;
up to the largest length with at most 100,000 words, `--max-words`, if there are
more) and on 50 random words up to length 300
(`--random-words`, `--max-length`), both in exact arithmetic and with every
aggregate and element-wise output rounded down to a multiple of 2^-p
(`--precision p`, default 1). It prints AGREES (exit code 0), DISAGREES with the
word (2), or UNSUPPORTED (1) for a C-RASP program that recurses through `#<`,
which Definition 2 of the paper excludes, or for a code with more than 2^31 - 1
values. `--json` prints the sizes and the verdict as JSON instead of the program,
`--out` also writes the program as JSON for `drasp eval`, and `--no-check` skips
the comparison. The program is built for the positions 0 to `--max-length`, so
T = 301 by default, and the sizes give its width also as a T + b, since the
positional variable has T values.

The C-RASP translation needs the positional variable only for `#<` and `%`; it is
exact at every precision p >= 0. The B-RASP translation always reads the position
and is exact for p >= 1. The query and key codes of a B-RASP attention operator
grow exponentially in the number of operators its score reads, like the latches
of the direct circuit; operators that depend only on the symbol are coded by the
symbol when there are fewer symbols than valuations of them. The D-RASP section
of the paper and its appendix give the constructions and the proofs.

## The check of the paper

    python3 benchmarks/drasp/drasp_check.py -j 8 \
        --table paper/drasp-table.tex --macros paper/drasp-numbers.tex

translates every distinct B-RASP and C-RASP program under `benchmarks/`,
`brasp/examples/` and `crasp/examples/` (in a git checkout, the files that git
does not ignore), checks it at precision 1 (B-RASP) or 0
(C-RASP), records one JSON line per program in
`benchmarks/drasp/results/check.jsonl` (a rerun resumes, and checks a program
again if the check it gets has changed), and prints the verdicts
and sizes per language and origin (reference programs, learned programs, and
generated programs such as the parameterized verification instances; the summary
takes the origin of every program from the current tree). Programs larger than
8,000 bytes (`--large`; the biggest verification instances, of nesting depth up to
64,000) with fewer than 30 letters are checked on all words up to the largest
length, at most 4, with at most 30 words, and on 3 random words up to length 12.
With 30 or more letters, these 30 words would be the empty word alone, so the
large programs with that many letters get the full check. C-RASP files without an
`Out` rule are skipped. If the full check takes longer than `--timeout` seconds
(default 1800), the shorter check follows, and if a shorter check takes that long
too, the record keeps the sizes of the translation and has the verdict TIMEOUT
(`--retry-timeouts` checks such programs again, and the programs whose full check
took too long). Records also keep the time limit and the seconds that the check
took. The script exits with 1 if a translation disagrees or a run fails.

The paper's results are in `results/check-20261227.jsonl`, from three runs on 32
cores of a cluster node. The first, `results/check-20261227.sbatch`, checked every
program; the checks of the two largest instances did not finish within 30 minutes,
and the 15 programs of more than 8,000 bytes with 30 or more letters got the
shorter check, which saw only the empty word and 3 random words there. The second,
`results/check-20261227-rerun.sbatch`, checked these 17 programs again after the
rule above changed and the B-RASP evaluator became faster (it checks a program
once instead of for every word, collects the references of an operator in linear
instead of quadratic time, reads earlier values in place, and stops an attention
search at the first position that matches). Its first job recorded an error for
5 of them, because the copied sources were newer than the CLI's jar and the
workers rebuilt it at the same time; a second job of the same script checked
those 5. The full check of the largest instance,
`two_var__monotone_past__sigma-256`, took more than 30 minutes, and the shorter
check followed. The third, `results/check-20261227-rerun2.sbatch`, checked
that program again after the D-RASP side became faster too: the translation
collects the references of an operator in linear time, the B-RASP evaluator and
the D-RASP interpreter merge chains of conjunctions (disjunctions) into one
before they evaluate them, so that they stop at the first false (true) operand
without descending through the chain, and the interpreter keeps the score of an
attention select for every pair of query and key digits that it has met. These
changes keep every answer. The summary uses the last record of every program.
