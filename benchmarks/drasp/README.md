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
`brasp/examples/` and `crasp/examples/`, checks it at precision 1 (B-RASP) or 0
(C-RASP), records one JSON line per program in
`benchmarks/drasp/results/check.jsonl` (a rerun resumes), and prints the verdicts
and sizes per language and origin (reference programs, learned programs, and
generated programs such as the parameterized verification instances; the summary
takes the origin of every program from the current tree). Programs larger than
8,000 bytes (`--large`; the biggest verification instances, of nesting depth up to
64,000) are checked on all words up to the largest length, at most 4, with at most
30 words (only the empty word for alphabets of 30 or more letters), and on 3 random
words up to length 12. C-RASP files without an `Out` rule are
skipped. If a check takes longer than `--timeout` seconds (default 1800; RASPV's
B-RASP evaluator is slow on the largest instances), the record keeps the sizes of
the translation and has the verdict TIMEOUT. The script exits with 1 if a
translation disagrees or a run fails.
