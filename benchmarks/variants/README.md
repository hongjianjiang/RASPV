# More RASP variants

`./raspv rasp` reads four more languages besides B-RASP, C-RASP and D-RASP:

| Language | Files | What is read |
| --- | --- | --- |
| RASP (Weiss, Goldberg and Yahav, ICML 2021) | `.rasp`, the syntax of the authors' interpreter | acceptors: the value of one s-op at the last position; see [below](#the-original-rasp) |
| Transformer Programs (Friedman, Wettig and Chen, NeurIPS 2023) | the published `.py` file with its `_weights.csv` | whole programs, causal, up to their own maximum length; a word is accepted when its last letter gets the label `--label` (default `T`) |
| RASP-L (Zhou et al., ICLR 2024) | Python in the style of `np_rasp`, with `alphabet = {...}` and `accept(x)` | causal programs; integers are unbounded instead of 8-bit |
| S-RASP (Strobl et al., TACL 2025) | `.brasp` syntax with `psum`, `pos` and arithmetic | acceptors whose attention sees earlier positions only; no string output |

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
within the length bound, proves the relation; then it calls the solver of `--route`.

**Length bounds.** A count or a position used as a symbol (in a selector, a table, or summed
again) has unboundedly many values. Such programs are refused unless `--max-length N` is
given; the result then covers words of up to N letters only. Transformer Programs have one
position per input slot and thus always have a bound.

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

## Outputs at every position

`--outputs sequence` compares what two programs give at **every position** of every word up to a
length bound, and the programs may look ahead. It runs both programs directly, on all
processors, without a solver and without C-RASP. A result covers the words up to the bound only.

```sh
./raspv rasp eval benchmarks/variants/references/sort.rasp 3142 --outputs sequence      # 1 2 3 4
./raspv rasp verify equivalent RASP/paper_examples.rasp benchmarks/variants/references/reverse.rasp \
    --output reverse --alphabet "0 1 2 3 4" --outputs sequence --max-length 6
```

- `verify` reports the first wrong word and position; `--count` counts the wrong words and positions
  of every length, and `--min-length N` leaves out shorter words. `UNKNOWN` means the time ran out.
- Original RASP and Transformer Programs may look ahead. RASP-L and S-RASP programs are causal as
  RASPV reads them; their outputs before the last position are compared too. For C-RASP the output at a position says
  whether the word up to there is accepted.
- Compared are the positions of the word itself, not those of `<s>` and `</s>`. Outputs are compared
  as text; true is `1` and false `0`. A word on which a RASP program stops with an error has the output `ERROR`.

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
- `references/*.srasp`: the labels T (balanced), P (proper prefix) and F (dead) of the Dyck-1 and
  Dyck-2 tasks of Friedman et al., in S-RASP.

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
