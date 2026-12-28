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

`raspv drasp translate PROGRAM.json --to crasp --precision p` translates back: a
D-RASP program without `pos` and without selectors (all aggregates uniform) becomes
a C-RASP program that accepts the same nonempty words under the rounded semantics
with precision p (default 0), the direction from D-RASP to C-RASP of Theorem 2.1 of
Huang et al. Every coordinate of a variable becomes a case split over C-RASP
formulas; a uniform average compared with a constant becomes a comparison of
counts, and an average read otherwise gets a case for each of its values, a
multiple of 2^-p, so that the C-RASP program grows with 2^p. The command prints
UNSUPPORTED (exit code 1) for a program that reads `pos` or has a selector, and
notes when the D-RASP program accepts the empty word, which C-RASP rejects.

With `--exact`, the default for a program that predicts next symbols (`"next"`
in the JSON, as in the decompiled programs of Huang et al.), the translation works
in exact arithmetic and also covers selectors whose queries and keys are computed
from the symbol, as long as only the output reads the aggregates and these share
their selectors: an aggregate is then a ratio of weighted counts, and the sign of
a logit is the sign of a comparison of counts. Attention weights exp(logit) are
rounded to the significant digits that the selector gives (`"digits"`).
`raspv drasp compare PROGRAM.json REFERENCE.crasp` compares a D-RASP program with
a B-RASP or C-RASP program on every short word and on random longer words, and
`raspv drasp eval PROGRAM.json "a^27355116 d a"` decides a word given as runs.

The C-RASP translation needs the positional variable only for `#<` and `%`; it is
exact at every precision p >= 0. The B-RASP translation always reads the position
and is exact for p >= 1. The query and key codes of a B-RASP attention operator
grow exponentially in the number of operators its score reads, like the latches
of the direct circuit; operators that depend only on the symbol are coded by the
symbol when there are fewer symbols than valuations of them. Section 3 of
the paper and its Appendix A give the constructions and the proofs.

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
`Out` rule are skipped. Placeholder files, which stand in for a missing program and
say so in a comment that starts with `STUB` (such as `crasp/examples/tomita-3.crasp`,
whose alphabet the C-RASP learner needs), are not programs: the check and the
summary leave them out (the runs of 2026-12-27 still checked four of them). If the
full check takes longer than `--timeout` seconds (default 1800), the shorter check
follows, and if a shorter check takes that long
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

## The round trips of the paper

    python3 benchmarks/drasp/drasp_roundtrip.py -j 3 \
        --out benchmarks/drasp/results/roundtrip-20261227.jsonl --macros paper/drasp-roundtrip.tex

takes the C-RASP programs whose translations into D-RASP agree with the evaluator
and do not read `pos` in `results/check-20261227.jsonl`, without the placeholder
files (the translations of the others read `pos` for `#<` or `%`), translates each
D-RASP program back into C-RASP
at precisions 0 to 3, and proves the translation back at precision 0 equivalent to
the source with `raspv crasp verify equivalent` (the default route, Kind2 on
Lustre, 120 seconds; `--timeout`). These D-RASP programs compare averages only with
0, so the translation back is the same at every precision, which the records
confirm for 0 to 3. One JSON line per program records the sizes (operators and
characters of both C-RASP programs, operations of the D-RASP program), the seconds
of every step and the verdict; a rerun resumes. The translations back stay in a
temporary directory, since C-RASP files under `benchmarks/` would count as programs
of the artifact. The paper's results are in `results/roundtrip-20261227.jsonl`, from
a run on the Intel machine of the paper with 3 workers.

## The decompiled programs of the paper

`decompiled/` holds four programs that Huang et al. decompiled from trained
transformers, with the values read off the heatmaps of their paper (see the README
there). The paper's results come from

    python3 benchmarks/drasp/decompiled_robustness.py
    git clone https://github.com/lacoco-lab/decompiling_transformers /tmp/decompiling_transformers
    python3 benchmarks/drasp/decompiled_transformer.py \
        --models /tmp/decompiling_transformers/share/saved_models
    python3 benchmarks/drasp/drasp_decompiled.py \
        --macros paper/drasp-decompiled.tex --table paper/drasp-decompiled-table.tex

`drasp_decompiled.py` compares each program with the reference program of its
language (`drasp compare`), translates it back (`drasp translate`), proves the
translation equivalent to the reference with Kind2 (600 seconds), and decides long
words given as runs (`drasp eval`); it writes `results/decompiled-20261228.jsonl`,
and its macros include the numbers of the other two scripts, so it runs last.
`decompiled_robustness.py`, in NumPy and exact rational arithmetic and independent
of RASPV, checks that the verdicts survive the errors of reading the heatmaps
(`results/decompiled-robustness-20261228.json`). `decompiled_transformer.py` runs the
trained Tomita 7 transformer of Huang et al. in NumPy on the word that refutes its
decompiled program (`results/decompiled-transformer-20261228.json`); their repository
has no licence file, so its models are not part of this artifact.
