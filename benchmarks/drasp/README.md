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
a B-RASP, C-RASP or D-RASP program on every short word and on random longer words, and
`raspv drasp eval PROGRAM.json "a^27355116 d a"` decides a word given as runs.

The C-RASP translation needs the positional variable only for `#<` and `%`; it is
exact at every precision p >= 0. The B-RASP translation always reads the position
and is exact for p >= 1. The query and key codes of a B-RASP attention operator
grow exponentially in the number of operators its score reads, like the latches
of the direct circuit; operators that depend only on the symbol are coded by the
symbol when there are fewer symbols than valuations of them. Section 3 of
the paper and its Appendix A give the constructions and the proofs.

## Verifying D-RASP programs directly

    ./raspv drasp verify equivalent PROGRAM.json REFERENCE.crasp --timeout 120
    ./raspv drasp verify subset PROGRAM.json REFERENCE.crasp --lustre program.lus
    ./raspv drasp verify equivalent PROGRAM.json REFERENCE.json
    ./raspv drasp verify empty PROGRAM.json
    ./raspv drasp verify universal PROGRAM.json

`drasp verify` decides whether a D-RASP program accepts the same words as a reference
(`equivalent`), only words of it (`subset`) or none of them (`disjoint`), for every
length from 1 on, without translating the D-RASP program back to C-RASP. Two relations
take no reference: `empty` holds if the program accepts no nonempty word, `universal` if
it accepts every nonempty word over its alphabet; a word that it accepts or rejects
refutes them. No relation looks at the empty word. All five work on every route. The reference
is a C-RASP program, a B-RASP program (`.brasp`) or a D-RASP program in JSON; a D-RASP reference
goes through the same encoding as the program, so it must lie in the fragment below. It writes
both programs as one Lustre node in integer arithmetic and asks Kind2: an average
is a fraction whose numerator and denominator are running sums, a comparison of
averages is cross-multiplied, a running sum of a uniform or bilinear aggregate is
split into one counter per indicator of the value, as C-RASP counts, `Shift` is a
chain of delays and `%` is `mod`. The comparison node only reads letters, so that
Kind2's invariants need not hold for codes that no word has. It prints PROVED (exit
code 0), REFUTED with a word that both interpreters confirm (2), UNKNOWN (3) or
UNSUPPORTED (1): attention selectors that do not meet the conditions of the next section,
and selectors whose query or key is an average (the weight exp(logit) of a varying rational has no exact integer
encoding), are outside the encoding. A program that predicts next symbols (`"next"`)
accepts a word when the position before each letter allows it and the last position
allows the end. `python3 benchmarks/drasp/drasp_direct.py -j 2
--limit 300` exports the programs of `results/check-20261227.jsonl` that agree with
their C-RASP program (a spread sample of 300 of them), verifies each export against
it and summarizes the verdicts; `--shard K/N` verifies every N-th program from the
K-th on, one array job each, and `--summarize-only` summarizes the joined results.
`results/direct-20261228.jsonl` holds all 1,764 checks (job 55372711, logs and parts in
`results/direct-20261228/`): 1,593 PROVED, 171 UNKNOWN. The job ran the encoder before
the fix for one-letter alphabets, which changes only aggregates with bilinear selectors
(`bilinear()` in `DraspLustre.scala`); translations of C-RASP programs have none, only
uniform aggregates and shifts (`uniform()`, `shift()`), so the records stand.

    ./raspv drasp verify equivalent PROGRAM.json REFERENCE.json --route chc

`--route` picks how the check is decided. `kind2` (default) is the encoding above. The
other routes turn the same Lustre program into a transition system over few state
variables (`raspv.lustre.Horn`): the calls are inlined, sums that the program and the
reference share, or that follow from others, are kept once, and a value one position
earlier is computed from the state instead of stored. `chc` sends the system as Horn
clauses to Z3 (Spacer) and Eldarica in parallel, with affine equalities that Z3 proved
inductive (`RASPV_CHC_LEMMAS=0` leaves them out), `z3` and `eldarica` to one of them, and
`kind2-ts` as one Lustre node to Kind2. Before a solver starts, these routes run the
system on short words, breadth first, for at most 5 s or 50,000 states
(`RASPV_CHC_SEARCH=0` turns this off); the line `solver:` says who answered. The solvers
decide systems with products of sums less often: a comparison of two averages is
cross-multiplied here too. `drasp_horn.py` runs a route on checks that Kind2 decided and
on those that it left undecided; the runs of 29 December 2026 are in `results/chc-20261229/`.

### Translations of B-RASP programs

    ./raspv brasp translate PROGRAM.brasp --to drasp --json --out program.json --no-check
    ./raspv drasp verify equivalent program.json PROGRAM.brasp
    ./raspv drasp verify equivalent program.json PROGRAM.brasp --route chc

The attention selectors of these translations give the positions k < i where the score holds the
weight 2^(k+1) (rightmost) or 2^-(k+1) (leftmost), and the position i itself 1 or 2^-(i+1). The
encoding has no weights. Let c be the last (first) position k < i where the score holds, or i if there
is none. Its weight is larger than the sum of all other weights, so the average of a coordinate that
is 0 or 1 at every position is above 1/2 if the coordinate is 1 at c, and below 1/2 if it is 0 there. A
latch for every value of the query therefore keeps the value at c. This needs no bound on
the length. The encoder checks the conditions on the D-RASP program itself, whoever wrote it:

- the attention selector is the only selector of its aggregate;
- every coordinate of the average that is read is 0 or 1 by its definition;
- the average is only compared with 1/2, or with a constant that no number in [0, 1] can cross (any
  other threshold can read the wrong value on some word);
- the query and key codes are pos + T (bits), each bit at its own power of two, for the number T of
  positions of the program, and nothing else reads them.

Any other use of these selectors is UNSUPPORTED, with the reason. A program file has a fixed number T of
positions and is defined on words shorter than T. T occurs only in the codes and in the width of the
one-hot position, and a verdict is about the family of these programs for all T: as for `Shift` and `%`,
the position is unbounded.

A `.brasp` reference is encoded by the direct circuit of `brasp verify` (B-RASP, past LTL, AIGER), which
shares no code with the translation to D-RASP, and `CircuitLustre` writes the circuit as a Lustre node. Both
sides then have finitely many states. `drasp_brasp.py` verifies the translations of the B-RASP programs of
`results/check-20261227.jsonl` against their sources, with Kind2 and then with Eldarica and Z3 on what
Kind2 leaves undecided.

### Programs that output a sequence

A D-RASP program can give a symbol at every position instead of accepting words. In the
JSON, `"symbols"` holds the names of the output symbols and the projections and bias
of their logits. The output at a position is the symbol with the largest logit. The
evaluation of Huang et al. takes an argmax there, where a tie goes to one of the
largest (NumPy takes the first; PyTorch does not promise which). In RASPV **a tie
gives no output**, which differs from every symbol, in the checks below and when the
program runs on its own output.

    ./raspv drasp eval PROGRAM.json "l l r"              # the output at every letter; - for none
    ./raspv drasp generate PROGRAM.json "c a b sep"      # append outputs while they are letters
    ./raspv drasp symbols REFERENCE.crasp --out P.json   # the rules Out_x as a D-RASP program
    ./raspv drasp verify outputs PROGRAM.json REFERENCE
    ./raspv drasp verify generates PROGRAM.json REFERENCE

`REFERENCE` is a D-RASP program with a symbol output, or a `.crasp` or `.brasp` program
with a Boolean rule `Out_x` for every output symbol `x`. Two more rules are optional:
only words in which `Valid` holds at every position count, and outputs are compared
only where `Check` holds. An output symbol of the program without a rule is never
right, and `verify` names such symbols.

- `outputs`: both give the same output at every position where `Check` holds, on every
  word that counts. D-RASP never looks ahead, so it is enough to compare the last
  position of every word. The output at BOS, before the first letter, is not compared.
- `generates`: the program reads its own output. After a position where `Check` holds,
  the next letter must be the output of the reference there; other words do not count.
  If the next output is right after every such word, then by induction the program,
  run on its own output, writes what the reference writes, until an output is no
  letter.

One comparison per output symbol, joined into one property, goes to the routes of the
section above, so PROVED holds for words of every length. Before that, `verify` runs
both programs on short words (100,000 letters in all; `RASPV_CHC_SEARCH=0` switches
this off). If only finitely many words count and it has seen all, it prints PROVED
without a solver. `--max-length N` runs both programs on every word up to `N` letters
and uses no solver: REFUTED, or BOUNDED (exit code 3) if they agree, which is not a
proof for longer words. Programs outside the Lustre encoding are UNSUPPORTED; they can
still be compared with `--max-length`.

[`sequences/`](sequences/) holds examples, all written by `make.py`:

| Programs | Relation | Task |
|---|---|---|
| `majority-huang`, `most-frequent-huang` | `generates` | the programs of Huang et al. for Majority and Most Frequent, with all their matrices; one output, at `sep` |
| `most-frequent-so-far`, `-2` | `outputs` | the most frequent letter so far; no output on a tie |
| `dyck-labels`, `-2` | `outputs` | T, P or F for balanced, can be completed, neither |
| `position-parity`, `-2` | `outputs` | whether the number of letters is odd |
| `last-of-kind`, `-2` | `outputs` | the last `a` or `b`, skipping `c`; translations of two B-RASP programs |
| `sort-2`, `-3`, `-4` | `generates` | `s sep sorted(s) eos` over 2, 3 and 4 letters, with repeated letters |
| `count-5`, `-8` | `generates` | `i j sep i i+1 ... j eos`; finitely many words |
| `unique-reverse-4` | `generates` | `s sep reverse(s) eos` without repeated letters; finitely many words |

Only the first two are programs of Huang et al. Their programs for Sort and Count have
an element-wise operation that the paper shows by plots of samples and not by a
formula, so they cannot be rebuilt from it; `sort-*` and `count-*` are our own. In
their Sort the input numbers never repeat, so there are finitely many inputs for a
given alphabet; `sort-*` allows repeated letters. The parity of the number of one
letter is not among the examples: the encoding has `mod` for the position only.

**Results** (2 January 2027, [`results/sequences-20270102`](results/sequences-20270102/), by `sequences/run.py`; one solver
at a time, 120 s each, without the search on short words). All 20 comparisons are proved for words of every length:

| Program | Reference | Kind2 | Eldarica | Z3 |
|---|---|---|---|---|
| `majority-huang` | `majority.crasp` | 2.3 s | 4.2 s | 0.8 s |
| `most-frequent-huang` | `most-frequent.crasp` | open | open | 24.9 s |
| `most-frequent-so-far` | `most-frequent-so-far.crasp` | 1.8 s | 1.6 s \* | 0.7 s \* |
| `most-frequent-so-far-2` | `most-frequent-so-far.crasp` | 1.9 s | 3.2 s | 0.8 s |
| `most-frequent-so-far-2` | `most-frequent-so-far.json` | 1.8 s | 3.2 s | 0.8 s |
| `dyck-labels` | `dyck-labels.crasp` | 1.8 s | 2.3 s | 0.8 s |
| `dyck-labels-2` | `dyck-labels.crasp` | 1.9 s | 2.5 s | 0.8 s |
| `dyck-labels-2` | `dyck-labels.json` | 1.8 s | 2.4 s | 0.8 s |
| `position-parity` | `position-parity.crasp` | 1.1 s | 1.8 s | 0.8 s |
| `position-parity-2` | `position-parity.crasp` | 1.2 s | 1.9 s | 0.8 s |
| `position-parity-2` | `position-parity.json` | 1.1 s | 1.9 s | 0.7 s |
| `last-of-kind` | `last-of-kind.brasp` | 2.5 s | 11.8 s | 1.9 s |
| `last-of-kind-2` | `last-of-kind.brasp` | 2.2 s | 13.8 s | 1.9 s |
| `last-of-kind-2` | `last-of-kind.json` | 1.2 s | 89.1 s | 0.9 s |
| `sort-2` | `sort-2.crasp` | 2.7 s | 3.9 s | 0.8 s |
| `sort-3` | `sort-3.crasp` | 4.3 s | 6.0 s | 0.9 s |
| `sort-4` | `sort-4.crasp` | 7.0 s | 7.1 s | 0.9 s |
| `count-5` | `count-5.crasp` | 2.0 s | open | 8.1 s |
| `count-8` | `count-8.crasp` | 3.5 s | open | 67.9 s |
| `unique-reverse-4` | `unique-reverse-4.crasp` | 10.7 s | open | 92.0 s |

\* simplified to true before the solver starts. The proof of `most-frequent-huang` (26 letters) comes from Z3 alone. With an
error in the program (two outputs exchanged, or an output without weights), Kind2 and Z3 each refute all 40 programs, Eldarica
30; the interpreters confirm every counterexample.

`sequences/check_references.py` compares every reference with a definition of its task
in Python, on all short words.

## Learning and synthesizing D-RASP programs

    ./raspv drasp learn --data train.csv --alphabet a,b --out program.json
    ./raspv drasp synthesize --data train.csv --alphabet a,b \
        --reference benchmarks/drasp/references/classic/anbn.json --out program.json
    ./raspv drasp synthesize --learner template --no-search ...        # the older loop

`drasp learn` fits a two-layer D-RASP program to labelled words: layer-1 heads
average the symbol with a bilinear selector on the query and key symbols, or shift
by one or two positions; threshold units over these averages, the symbol and the
position modulo 2 and 3 form a vector that layer-2 heads average; the program accepts
when a conjunction of threshold units holds. Logits and weights are integers in
`[-r, r]` (`--range`), logits in units of log 2, so that every attention weight is a
power of two and the learner scores candidates exactly as the interpreter runs them.
The search is simulated annealing on the balanced error plus a size penalty
(`--iters`, `--restarts`, `--seed`); a program that fits loses every parameter it
does not need. `drasp synthesize` learns, verifies the program with `drasp verify`,
adds the word that refutes it and repeats, as `crasp synthesize` does. By default, it
searches bottom-up over facts such as counts and earlier letters, as `rasp synthesize`
does; where that finds no program that fits, further stages add negated facts of the last
stage, longer chains, residues of the position up to 8, the last four letters, larger
constants, and an output of up to ten facts or of alternatives (`--learner growing`).
After a counterexample, it also adds up to 40 other words on which the program is wrong
(`--more-words`). It looks for a short counterexample before it calls Kind2.
`--learner bottom-up` leaves the further stages and words out, `--learner template` uses the
learner of `drasp learn` with its options, and `--no-search` asks Kind2 at once.
The first two learners take at most 26 symbols.
`benchmarks/learning/run_synthesize.py --learners drasp` runs the loop on a benchmark, with
the template learner and without the search unless it gets `--drasp-learner growing` (or
`bottom-up`) and `--drasp-search`, so that the older runs can be repeated. The
reference is a D-RASP program or a C-RASP program: `run_synthesize.py` takes the C-RASP
references, or with `--drasp-references benchmarks/drasp/references/SET` the D-RASP ones.

`references/SET/LANGUAGE.json` holds a D-RASP reference for each of the 75 languages of
the synthesis benchmark. `drasp_references.py` makes them from the C-RASP references;
`references/manifest.json` records the source of each, the checksums and Kind2's verdict
on their equivalence. The paper's synthesis runs use these references
(`results/synth-drasp-bottom-up-cluster-20261231` for `--learner bottom-up`, and
`results/synth-drasp-search-all-20261230` for the template learner). `results/synth-drasp-growing-20261231`
compares `growing` with `bottom-up` on these languages and on those of `../random_languages`. `benchmarks/learning/results/synth-drasp-only-20261229` holds the
runs of the template learner without the search, and `synth-drasp-20261228` those against the
C-RASP references.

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

## Compile to transformers

`raspv drasp compile P.json --max-length N --out MODEL.npz` writes the weights of a
causal softmax transformer with ReLU feed-forward layers and no layer normalization:

| D-RASP | transformer |
| --- | --- |
| `token`, `pos` | one-hot embeddings |
| `aggregate` with its `select`s | an attention head; the logits of several selectors add up |
| `element_wise_op` | ReLU neurons; copies, sums and functions of one categorical variable need none |
| `project`, the output | the linear readout |

It then compares the transformer with the exact D-RASP interpreter on every word of up
to `--check-length` letters and on random longer ones, and prints `AGREES`, `DISAGREES`
(with a word) or `UNSUPPORTED`. `cli/drasp/run_transformer.py` runs a saved model with
NumPy. A few things to know:

- The transformers are tested, not proved. A comparison becomes a steep step whose slope
  follows from the smallest nonzero difference that exact arithmetic allows on words of
  up to N letters. When that is known for every comparison, the command says that every
  threshold keeps its margin.
- N defaults to 10. A program that reads `pos` needs N + 1 positions (`--max-length` of
  the translation), and its transformer grows with N.
- The arithmetic is 64-bit. The decompiled Tomita 7 program has output logits very close
  to 0 (about 1e-13), whose signs 32-bit arithmetic gets wrong on a few words.
- B-RASP's rightmost and leftmost selections use the weights 16^(k+1) and 16^-(k+1)
  instead of the 2^(k+1) and 2^-(k+1) of the D-RASP program. They choose the same
  position; with powers of two, an average can miss the threshold 1/2 by only 2^-N.
- The logits of selectors on categorical variables are the logarithms of the
  interpreter's rounded weights (`digits`), so both use the same weights.

`python3 benchmarks/drasp/drasp_compile.py -j 4` compiles the translations of the Classic
references and of learned programs, and the four decompiled programs.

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
