# More RASP variants

`./raspv rasp` reads three more languages besides B-RASP, C-RASP and D-RASP:

| Language | Files | What is read |
| --- | --- | --- |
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

**How it works.** A vector with finitely many values becomes one Boolean per value, and a
count a linear combination of C-RASP counters. Attention to one position becomes a Boolean
that remembers the value seen there, with C-RASP's `#<(1)`; `raspv crasp compile` therefore
refuses these programs (recursion through the past has no fixed-depth transformer).

## Files

- `rasp-l/`, `s-rasp/`: small example programs; `rasp-l/dyck-1-bug.py` is wrong on purpose.
- `references/`: the labels T (balanced), P (proper prefix) and F (dead) of the Dyck-1 and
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
