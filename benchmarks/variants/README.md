# More RASP variants

`./raspv rasp` reads four more languages besides B-RASP, C-RASP and D-RASP:

| Language | Files | What is read |
| --- | --- | --- |
| RASP (Weiss, Goldberg and Yahav, ICML 2021) | `.rasp`, the syntax of the authors' interpreter | the value of one s-op, at the last position for acceptors; see [below](#the-original-rasp) |
| Transformer Programs (Friedman, Wettig and Chen, NeurIPS 2023) | the published `.py` file with its `_weights.csv` | whole programs, causal; with scores for positions, up to their own maximum length, and otherwise of every length; a word is accepted when its last letter gets the label `--label` (default `T`) |
| RASP-L (Zhou et al., ICLR 2024) | Python in the style of `np_rasp`, with `alphabet = {...}` and `accept(x)` | causal programs; integers are unbounded instead of 8-bit |
| S-RASP (Strobl et al., TACL 2025) | `.brasp` syntax with `psum`, `pos` and arithmetic | programs whose attention sees earlier positions only |

Each program becomes a C-RASP program, so all C-RASP routes verify it, and programs in
different languages (`.brasp` and `.crasp` files too) can be compared with each other:

```sh
./raspv rasp verify equivalent benchmarks/variants/rasp-l/dyck-1.py benchmarks/learning/reference/classic/dyck-1.crasp
./raspv rasp verify equivalent benchmarks/learning/reference/classic/tomita-2.brasp benchmarks/learning/reference/classic/tomita-2.crasp
./raspv rasp translate benchmarks/variants/s-rasp/anbn.srasp --out /tmp/anbn.crasp
./raspv rasp eval benchmarks/variants/s-rasp/anbn.srasp aabb
./raspv rasp check benchmarks/variants/rasp-l/majority.py     # program against its translation
```

`verify` compares nonempty words. It first runs both programs on the `--max-words` (default
5000) shortest words, which finds the shortest counterexample or, if these are all the words
within the length bound, proves the relation; then it calls the solver of `--route`. The default is `chc`:
Eldarica and Z3 in parallel. Two kinds of programs go to Kind2 instead, because the Horn-clause routes cannot read them:
those with constants that do not fit in 32 bits, such as the weights of the published Dyck programs, and some with
`select_closest` (below). `raspv` prints the route that it used. With an explicit `--route` there is no such switch.

**Length bounds.** A count or a position used as a symbol (in a selector, a table, or summed
again) has unboundedly many values. Such programs are refused unless `--max-length N` is
given; the result then covers words of up to N letters only. Transformer Programs with scores for
positions have one position per input slot and thus always have a bound; those without scores
for positions have none, and may use counts in tables (next paragraph).

**Counts in the tables of Transformer Programs.** The published programs look up one count or a pair of
counts in sets of constants, and every value that is not listed gets the last `return`, whatever its size.
For programs without scores for positions `raspv` verifies such tables for words of every length: it runs the function
on sample values, notes every constant that a count is compared with, and so splits the
integers into finitely many parts on which the function does not change. A count becomes the question in which
part it lies, which C-RASP can ask. This also holds for

- tables that mix counts, positions, letters and values of other tables;
- `==`, `!=`, `<`, `<=`, `>`, `>=`, `in` and `not in` with constants, also inside tuples;
- predicates of `select` that read a count or a position as the query, the key or both. A query without a case selects nothing.
  The published programs do not do this.

Still refused (`UNSUPPORTED`) without `--max-length N`:

- a table **without a default** that leaves out a value a count may have. The published code then goes on with `None`
  and stops with a `KeyError` when it looks up its score. A table whose cases cover all values is read;
- a count that is compared with another count, used in arithmetic, returned as the result of a table, copied by attention, or scored
  per value;
- a sum over a count (`aggregate_sum` of another count), and every table over such a sum;
- a result of a table without a row in the weights file.

`raspv rasp check FILE` compares the translation with the program itself, without a solver. Examples, each with a
wrong version that first differs on a word of 14 or 15 letters, and a reference:
`cli/src/test/resources/variants/unbounded/count-*.py` and `two-counts-in-table.py`.

**Letters that are their own closest match.** In `select_closest` the letter at position i may match itself. With M matches
up to i, itself and `<s>` included, the published code then chooses

- i itself, if there is no earlier match or the last one is more than M positions away;
- the last earlier match otherwise, also when it is exactly M positions away.

If i does not match, it chooses the last earlier match, and position 0 if there is none. The published code treats a match at
position 0 alone as no match, which gives position 0 as well. `raspv` reads this for words of every length:

- in C-RASP, if the choice follows from finitely many cases: all matches have the same value, all letters match, or the keys
  are positions of which at most 30 match;
- otherwise in Lustre, which gets a counter for the steps since the last match. C-RASP counts from the start of the word or a
  fixed number of steps back, and we know no C-RASP form of this comparison. Only Kind2 can use it, and
  `rasp verify` goes there by itself; `rasp translate` and the other routes, if chosen with `--route`, refuse it without
  `--max-length N`. `rasp check` runs the Lustre
  program on the words, without a solver.

Examples: `nearest-own.py`, `nearest-own.same.py`, `self-match.py` and `no-bos-match.py` in `cli/src/test/resources/variants/unbounded/`.

**Exact search.** With a length bound (`--max-length N`, or that of a Transformer Program),
`--route search` reads both programs on every word up to the bound, without a solver and
without the translation into C-RASP. It merges words of the same length that leave both
programs in the same states; when these states need too much memory, it reads the remaining
letters without merging, on half of the processors. It finds the shortest counterexample or
proves the relation up to the bound; `--count` goes on and counts all counterexamples.

```sh
./raspv rasp verify equivalent benchmarks/variants/rasp-l/dyck-1-bug.py benchmarks/learning/reference/classic/dyck-1.crasp \
    --route search --max-length 40 --count
```

**How it works.** A vector with finitely many values becomes one Boolean per value, and a
count a linear combination of C-RASP counters. Attention to one position becomes a Boolean
that remembers the value seen there, with C-RASP's `#<(1)`; `raspv crasp compile` therefore
refuses these programs (recursion through the past has no fixed-depth transformer).

## Learning

`rasp learn` learns an acceptor in the original RASP (`--dialect rasp`), RASP-L (`rasp-l`) or S-RASP
(`s-rasp`), or a Transformer Program (`transformer-program`, below), from labelled words, and `rasp synthesize` repeats learning and verification: it verifies the
program against a reference, adds the counterexample to the words, and learns again until the program is
proved equivalent on words of every length.

```sh
./raspv rasp synthesize --dialect rasp --data benchmarks/learning/classic/dyck-1/train.csv --alphabet a,b \
    --reference benchmarks/learning/reference/classic/dyck-1.crasp --out /tmp/dyck.rasp --log /tmp/dyck.jsonl
```

The learner is a bottom-up search, not the simulated annealing of the C-RASP learner. It builds truth values
and counts from the operations below, cheap ones first, keeps one expression for each behaviour on the words,
and returns the cheapest conjunction or disjunction of at most four truth values that labels every word
correctly. The first three languages share this search; they differ in the operations and in how a program is
written:

| Operation | RASP | RASP-L | S-RASP |
| --- | --- | --- | --- |
| symbol, position modulo 2, comparison of counts, Boolean connectives | yes | yes | yes |
| count of the positions so far where x holds | `selector_width(select(x, True, ==) and before)` | `cumsum(x)` | `psum(x)` |
| count of the positions so far with this symbol | `selector_width` | `num_prev(x, x)` | - |
| value one position before | `shift` (defined with `aggregate`) | `shift_right` | `rightmost(pos@j = pos@i - 1, ...)` |
| x held at some position so far | `has_focus` | `has_seen` | `rightmost(x@j, true)` |
| value at the nearest or first earlier position where x holds | - | - | `rightmost`, `leftmost` |

- `--learner growing` is off by default. Where the search above finds no program that fits, it goes on with the further stages
  of `drasp synthesize`, and `synthesize` then adds up to 40 other wrong words per counterexample (`--more-words`).
  With seed 1 it proves 72 to 73 of the 75 languages below instead of 59 to 60
  ([`learn-growing-seed1-20261231`](results/learn-growing-seed1-20261231/)).
- `--dialect crasp` runs the same search for C-RASP; `raspv crasp synthesize` keeps its own learner.
- Counts and positions are only compared, never used as symbols, so no learned program needs a length bound.
- The written file is read back and must give the learner's answers on the samples and the 1000 shortest words
  (of at most 40 letters).
- The result is `PROVED` (exit code 0) only after a proof for all lengths. With `--max-length N`, an
  undecided program is also compared on every word of up to N letters; agreement there is reported as
  `UNKNOWN` (exit code 3), with the length.
- The learner gives acceptors only (no output at every position), over letters a to z. The empty word is left out.
- Few or only short words need many rounds: from all words of up to 4 letters, Dyck-1 takes 13 rounds.

### Transformer Programs

The published Transformer Programs come from the gradient descent of their authors' code. `--dialect transformer-program`
does not repeat that. It runs the search above and writes what it finds as a Transformer Program without scores for
positions, in our own form: `--out NAME.py`, with the weights in `NAME_weights.csv`. The file runs by itself
(`python3 NAME.py aabb ab` prints the label of each word), and `raspv` reads it like any other Transformer Program.

```sh
./raspv rasp synthesize --dialect transformer-program --data benchmarks/learning/classic/anbn/train.csv --alphabet a,b \
    --reference benchmarks/learning/reference/classic/anbn.crasp --out /tmp/anbn.py
```

The learned programs have this shape:

| Part | Form |
| --- | --- |
| table | of one or two earlier variables, with the values 0 and 1; counts are compared with constants only |
| head of `select_closest` | reads the position before, or the nearest position with a key; a letter that has the key itself reads `<s>`, so that no letter competes with an earlier match |
| head of `select` and `aggregate_sum` | counts the positions so far whose value is in a set, or that have the same letter as this one |
| scores | by value for the word, heads and tables, by size for counts |
| labels | T accepts and has to beat F, for the facts about finitely many values, and F1, F2, ..., each for one linear inequality over counts |

The numbers of heads, tables and layers are not bounded. The labels F1, F2, ... are ours; the published Dyck programs have T and F only.
Two counts are thus compared only at the last letter, and only as part of a conjunction.

- **Found or not.** "fits" means that the program labels every sample correctly. "exhausted" means that no candidate does. The
  search is not complete, so that alone does not show that the shape has no such program.
- **Outside the shape.** Every variable of such a program depends on the word through a finite automaton, and at the end
  of aⁿ, aⁿb and bⁿa it, like every label, is constant from some n on. So the shape has no program for (aa)\* or Tomita 3, 5 and 6, which need a length
  or a count modulo 2 or 3. It has none for Dyck-1 either: in (aⁿbⁿ)ᵏ for large n and k, two of the blocks of b's start in the same state
  of the automaton, and moving a cycle of b's from the later to the earlier one changes no count and not the last state, but the word
  then closes more than it opens. Transformer Programs in general can do more, for example tables that compare two counts.
- The alphabet must be a, b, c, ... without a gap.

**Results** (30 December 2026, [`synth-variants-20261230`](../learning/results/synth-variants-20261230/),
one run each with seed 1; 300 training words, at most 10 rounds, 20 minutes per run, 120 s per check).
PROVED holds for words of every length.

| Languages with a C-RASP reference | C-RASP (recorded) | RASP | RASP-L | S-RASP |
| --- | --- | --- | --- | --- |
| Classic (12) | 9 | 11 | 11 | 11 |
| FLaRe (4) | 4 | 4 | 4 | 4 |
| Expressivity (21) | 8 | 13 | 13 | 12 |
| Subregular (38) | 21 | 31 | 32 | 32 |
| **proved, of 75** | **42** | **59** | **60** | **59** |
| refuted after 10 rounds | 28 | 13 | 13 | 14 |
| unknown | 5 | 3 | 2 | 2 |

- The columns do not compare the languages' expressive power or the solvers alone. The recorded C-RASP runs
  (`synth-20261222`) used simulated annealing, Kind2 and a cluster; these runs used the bottom-up search,
  Horn clauses and a laptop.
- The learner was developed while looking at the Classic languages; the other 63 were first run afterwards.
- The seven UNKNOWN runs each had a program that agrees with the reference on all words of up to 12 letters. That
  is no proof.
- `sp-no-abc` is the one language proved for C-RASP and for none of the three. a^n b^n c^n is refuted within
  10 rounds in all four.
- Every proved program labels all words of the held-out test files correctly (`heldout.py`).

`TABLE.md` there has every run, `COMMANDS.sh` repeats them, and `cluster/synth.sbatch` runs seeds 1 to 5 (not submitted).

## Outputs at every position

`--outputs sequence` compares what two programs give at **every position** of every word, and not only
whether they accept it. There are two ways, and a result says which words it covers:

| | words | how | programs |
| --- | --- | --- | --- |
| without `--max-length` | of **every length** | a solver (`--route`) | read only earlier letters, and have a translation |
| with `--max-length N` | of up to N letters | both programs run on every word, without a solver | any; they may look ahead |

```sh
./raspv rasp eval benchmarks/variants/sequences/majority.rasp aabbb --outputs sequence      # 1 1 1 0 2
./raspv rasp verify equivalent benchmarks/variants/sequences/majority.rasp \
    benchmarks/variants/sequences/majority.transformer.py --outputs sequence --route z3         # every length
./raspv rasp eval benchmarks/variants/references/sort.rasp 3142 --outputs sequence          # 1 2 3 4
./raspv rasp verify equivalent RASP/paper_examples.rasp benchmarks/variants/references/reverse.rasp \
    --output reverse --alphabet "0 1 2 3 4" --outputs sequence --max-length 6
```

- Compared are the positions of the word itself, not those of `<s>` and `</s>`. Outputs are compared
  as text; true is `1` and false `0`.
- For C-RASP the output is 1 where the word up to there is accepted by the rule `--output-rule` (default `Out`), else 0.
  If `Out` is a count rule, the output is its number. Without a rule `Out`, the output is the x whose rule `Out_x` holds.
- An original RASP program that stops with an error has the output `ERROR`, at all positions of that word.

**Every length.** A program that reads only earlier letters gives on a word, up to any position, what it gives on
the word that ends there. So two such programs agree at every position of every word if and only if they agree at the last
position of every word. `raspv` translates both into C-RASP with one rule per output symbol, runs them in
lockstep, and asks the solver for one property: each symbol is the output of both or of neither. Outputs that
are numbers without a bound, such as running counts, are compared by one equation. Before that, both programs run on the
`--max-words` shortest words. A counterexample of the solver is run on both programs before it is reported.
All routes read these programs, and the default is `chc` here too. `--lustre FILE` keeps what the solver reads:
SMT-LIB, or Lustre with `--route kind2`.

`UNSUPPORTED`, with the reason, means that there is no proof and that the shortest words show no difference:

- the program looks ahead, as sorting, reversing and the usual histogram do. Transformer Programs say so by their
  helper functions. For original RASP `raspv` has to prove from the selectors that the output does not look ahead;
- a count or a position without a bound is used as a symbol, as for acceptors;
- an unbounded RASP output is not always an integer, or may come with an error.

Transformer Programs with scores for positions read words up to their own length only, and are compared by running them.

[`sequences/`](sequences/) has seven tasks, each in three to five of the languages: labels of Dyck-1, the letter that
occurs more often, the letter before, whether a letter is new, the position modulo 3, and two numbers without a bound:
occurrences of the letter so far, and a's minus b's. `check.py` compares all 30 programs with definitions
in Python on every word of up to 10 letters (6 for three letters). `run.py` runs the solvers.

**Results** (2 January 2027, [`results/sequences-20270102`](results/sequences-20270102/), one solver at a time, each alone,
without trying short words first, 120 s limit):

| | runs | Kind2 | Eldarica | Z3 |
| --- | --- | --- | --- | --- |
| 23 programs against their C-RASP references, 7 against each other | 30 | 30 proved, at most 6 s | 30 proved, at most 9 s | 30 proved, at most 2 s |
| 23 programs with two planted errors each, one at a time | 46 | 46 refuted | 46 refuted | 46 refuted |

The times include starting `raspv`. Six of the 30 are simplified to true before Eldarica and Z3 start. Every one of the 138 counterexamples
was confirmed by running both programs, and the outputs of the reference on it are those of the definition in Python.
The tasks are small; the table says nothing about larger programs.

The tests in `EveryLengthSuite` compare the translation, without a solver, with runs of the programs: for the 30 examples,
for random RASP, RASP-L, S-RASP and C-RASP programs and for 60 random Transformer Programs.

**Up to a length.** `verify` reports the first wrong word and position; `--count` counts the wrong words and positions of
every length, and `--min-length N` leaves out shorter words. It uses all processors. `UNKNOWN` means the time ran out.

## The original RASP

A `.rasp` program accepts a word if the s-op named by `--output` (default: the last one
assigned) is true at the last position, or has the value `--label`. RASP has no fixed
alphabet, so give the symbols with `--alphabet "( )"` or a comment `# alphabet: ( )`. Symbols
that are not all letters are called a, b, c, … in this order; `--alphabet "a=( b=)"` chooses the letters, and
the tool prints them.

```sh
./raspv rasp verify equivalent benchmarks/variants/rasp/dyck-1.rasp benchmarks/learning/reference/classic/dyck-1.crasp --route chc
./raspv rasp verify equivalent benchmarks/variants/rasp/dyck-2-bug.rasp benchmarks/variants/references/dyck-2-T.srasp \
    --label T --route search --max-length 10
```

The authors' examples run unmodified (`git clone https://github.com/tech-srl/RASP`, commit
61dde62):

```sh
./raspv rasp verify equivalent RASP/paper_examples.rasp benchmarks/learning/reference/classic/dyck-1.crasp \
    --alphabet "( )" --output dyck1_ptf --label T --route chc
./raspv rasp verify equivalent RASP/paper_examples.rasp benchmarks/variants/references/dyck-2-T.srasp \
    --alphabet "( ) { }" --output dyck2_ptf --label T --route search --max-length 13
```

**What is read.** C-RASP sees earlier positions only. A value read at the last position may
look anywhere, since every position is an earlier one there: `length`, `count`, a histogram and
`reverse` are exact. A value read at other positions must not depend on later ones, and
`raspv` has to prove this from the selector (`indices <= indices`, a rank within equal values, …).

**What is refused**, with the name of the s-op or selector and never approximated:

- values that may depend on later positions and are read before the last one, as in sorting
  (`sort_bos`, `sort_by_most_freq` and `hist2_bos` of the authors' examples); `--outputs sequence` runs them;
- operations on such values that might be an error at an earlier position, because the original
  stops there: averages of several texts or Booleans, texts mixed with numbers, division;
- a count, a position or an average used as a symbol, unless `--max-length N` is given;
- averages of averages with too many values; a missing alphabet; an output with texts as values
  and no `--label`.

**Differences from the original interpreter.**

- Numbers are exact fractions, and the original's are floats. There `0.1 * 3 == 0.3` is false, and
  so is `22 * (15 / 22) == 15`; here both are true.
- A word on which the original stops with an error is rejected.
- The original also drops a definition that fails on its running example (`hello`); `raspv` does not.

`RaspSuite` compares the reader, the translation and the search with recorded answers of the
original interpreter for 48 programs (`cli/src/test/resources/variants/rasp/`).
`RASPV_RASP_RECORDS=DIR` runs the comparison on other recorded programs.

## Files

- `rasp/`: small example programs in the original RASP; `dyck-1-bug.rasp` and `dyck-2-bug.rasp`
  are wrong on purpose.
- `rasp-l/`, `s-rasp/`: small example programs; `rasp-l/dyck-1-bug.py` is wrong on purpose.
- `references/*.rasp`: sort, reverse, histogram, double histogram and most frequent symbols in the
  original RASP, for `--outputs sequence`.
- `sequences/`: programs that are compared at every position, with their C-RASP references, `check.py` and `run.py`.
- `references/*.srasp`: the labels T (balanced), P (proper prefix) and F (dead) of the Dyck-1 and
  Dyck-2 tasks of Friedman et al., in S-RASP.

## Transformer Programs of our own

A Transformer Program is read only if its helper functions are known: the published ones, which `raspv`
recognises by SHA-256 digests (their repository has no licence, so their text is not here), or our own ones in
[`Helpers.scala`](../../cli/src/main/scala/raspv/variants/Helpers.scala). Both kinds may not be mixed, and the end of a
published `run`, which picks the label, is recognised by a digest too. Our helpers need neither numpy nor pandas, and add the
scores as exact fractions. A program with them runs by itself in Python; `cli/src/test/resources/variants/` has examples.
In it, `run(tokens)` reads the weights with `read_weights(FILE)` and ends with
`return choose_labels(weights, by_value(weights, NAME, vector), by_size(weights, NAME, counts), ...)`.

## The published Dyck programs

The programs are not copied here, because their repository has no licence. To check them:

```sh
git clone https://github.com/princeton-nlp/TransformerPrograms   # commit 59970de
./raspv rasp verify equivalent TransformerPrograms/programs/rasp/dyck2/dyck2.py \
    benchmarks/variants/references/dyck-2-T.srasp --max-words 60000
```

They read at most 15 brackets. Letters: a = `(`, b = `)`, c = `{`, d = `}`. All four are refuted
for each label; the shortest counterexamples for T, all found by running short words:

| Program | Shortest counterexample | Program says | Correct |
| --- | --- | --- | --- |
| `rasp/dyck1` | `(((())()))` | P | T |
| `rasp_categorical_only/dyck1` | `((())(()()` | T | P |
| `rasp/dyck2` | `(()}` | T | F |
| `rasp_categorical_only/dyck2` | `((()})` | T | F |

Kind2 answered neither these questions nor the same ones cut to the lengths without a
counterexample within 90 s, and the Horn-clause routes do not read the programs' weights
(they do not fit in 32 bits).

`--route search --count` decides them. Compared with label T on all words of 1 to 15 brackets
(Intel Core i7-1068NG7 with 4 cores, 4 threads, `--timeout 1500`; raw logs in
[`results/published-20261229/`](results/published-20261229/)):

| Program | Wrong words | All words | Time |
| --- | --- | --- | --- |
| `rasp/dyck1` | 384 | 65,534 | 1.2 s |
| `rasp_categorical_only/dyck1` | 239 | 65,534 | 1.4 s |
| `rasp/dyck2` | 3,023,251 | 1,431,655,764 | 13 min 32 s |
| `rasp_categorical_only/dyck2` | 2,025,931 | 1,431,655,764 | 3 min 50 s |

Only 64,978 of the Dyck-2 words are balanced, so nearly all of these errors are words that
the programs wrongly call balanced.

## The published sequence programs

The other ten published programs label every position and look ahead. Compared with
`references/*.rasp` on **every** word that they can read (sort, reverse: 1 to 6 of 5 symbols; the
others: 1 to 7 of 6 symbols; logs in [`results/published-sequence-20261230/`](results/published-sequence-20261230/)):

| Program | Wrong words | All words | Wrong positions | Right positions, test words | Accuracy in the paper | Shortest wrong word |
| --- | --- | --- | --- | --- | --- | --- |
| `rasp/sort` | 9 | 19,530 | 0.01% | 99.98% | 99.83% | 3 4 0 4 4 |
| `rasp_categorical_only/sort` | 11 | 19,530 | 0.01% | 99.99% | 99.99% | 2 1 1 |
| `rasp/reverse` | 60 | 19,530 | 0.07% | 99.95% | 99.79% | 0 |
| `rasp_categorical_only/reverse` | 95 | 19,530 | 0.09% | 99.88% | 99.75% | 0 |
| `rasp/hist` | 106 | 335,922 | 0.03% | 100.00% | 100.00% | 1 1 1 1 1 1 |
| `rasp_categorical_only/hist` | 301,654 | 335,922 | 38.56% | 69.70% | 83.20% | 0 0 0 |
| `rasp/double_hist` | 15,170 | 335,922 | 2.74% | 98.76% | 98.40% | 0 |
| `rasp_categorical_only/double_hist` | 309,747 | 335,922 | 50.85% | 54.08% | 55.89% | 0 1 |
| `rasp/most_freq` | 294,002 | 335,922 | 26.26% | 75.40% | 75.69% | 0 1 |
| `rasp_categorical_only/most_freq` | 319,950 | 335,922 | 37.37% | 63.79% | 64.13% | 0 0 |

- The authors' accuracy is per position, on 10% of a sample of different words. "Test words" are
  the ones that their `data_utils.py` gives with the settings of `scripts/rasp.sh` and seed 0, labelled by their Python
  code. Which seed each published program was trained with is not stated, so these may include words it was trained on.
- By `scripts/rasp.sh`, training words have 1 to 6 or 1 to 7 letters, so all words above are within
  the training lengths.
- The original code gives the same outputs as RASPV on all test words, and on every wrong word of the
  five programs with at most 106 of them.
