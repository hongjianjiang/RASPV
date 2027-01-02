# Decompiled D-RASP programs of Huang et al.

Four of the nine formal-language programs that Huang et al. decompiled from trained transformers
("Discovering Interpretable Algorithms by Decompiling Transformers to RASP", arXiv 2602.08857v2,
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), Appendix K), as RASPV D-RASP programs with a next-symbol output: the four that read no
position and whose parameters the paper gives.

| File | Language | Their model (`share/saved_models`) | Figures |
|---|---|---|---|
| `tomita-2.json` | (10)* | `bce_tomita2-@1l1h16d3lr00drop` | 89 |
| `abcde-plus.json` | a+b+c+d+e+ | `bce_abcde-@1l1h16d3lr00drop` | 7, 85 |
| `abd-bc.json` | {a,b}\*d{b,c}\* | `bce_ab_d_bc-@1l1h16d3lr01drop` | 87 |
| `tomita-7.json` | 0\*1\*0\*1\* | `bce_tomita7-@2l1h16d3lr01drop` | 91 |

The program lines are copied from the paper. The paper prints no matrix: each is a heatmap with a
linear colour bar, and every cell was read from its colour (256 levels). Most matrices are integers
(their Appendix H rounds them), and each cell fits one integer exactly; the exceptions are the key
vector of `abd-bc` (Fig. 87b, error about 0.3) and the first selector of `tomita-7` (Fig. 91a, error
about 1). The `k==q` primitive of `tomita-7` is 10000 on the diagonal of the letters (Appendix H).

- Letters: Tomita 1 to 7 use 0 and 1; here a = 0 and b = 1, as in RASPV's reference programs.
- Rows and columns follow RASPV's token order (BOS, then the letters). Their sep, eos and pad rows
  never occur in an input and are left out; of the output columns only the letters and eos are read.
- Their transformers divide attention logits by sqrt(16) = 4 (one head of dimension 16), which their
  D-RASP definition leaves out; `"scale": "1/4"` keeps it. With it, `abd-bc` gives the attention
  values of their Fig. 88b; without it, it does not.
- exp(logit) is irrational, so each weight is rounded to 4 significant digits (`"digits": 4`).

Not here: D12 and (aa)\* (they read positions), D2 and D4 (their MLPs are shown only by sample
values) and Tomita 1 (the paper does not print its bias). Tomita 1 needs no numbers, though: its program, `prediction = sigmoid(bias)`,
predicts the same set at every position. Their Tomita 1 data label every position, BOS included,
with {1, eos} (`Tomita1Language` in `crasp/scripts/patching/patching_data.py`), and their accuracy
compares the whole vocabulary at every position, so a constant program scores 1 if its set is
{1, eos} and 0 otherwise. Any positive accuracy therefore forces {1, eos}, and the program accepts
exactly 1\*, the empty word included.

## Results

`benchmarks/drasp/drasp_decompiled.py` runs these commands on the four programs and records the
results in `../results/decompiled-20261228.jsonl`; `decompiled_robustness.py` checks that the
verdicts survive the reading errors, and `decompiled_transformer.py` runs the trained Tomita 7
transformer (from a clone of github.com/lacoco-lab/decompiling_transformers, which has no licence
file, so its models are not part of this artifact). The paper's Sect. 4 gives the results.

```
./raspv drasp show X.json                          # print the program as D-RASP code
./raspv drasp compare X.json benchmarks/literature/programs/crasp/X.crasp --check-length 12 --random-words 200
./raspv drasp translate X.json --to crasp --out X-back.crasp
./raspv crasp verify equivalent benchmarks/literature/programs/crasp/X.crasp X-back.crasp --timeout 600
./raspv drasp eval X.json "a^27355116 d a"        # a word given as runs
```

| Program | Short and random words | For all lengths |
|---|---|---|
| Tomita 2 | agrees on all 8,190 nonempty words up to length 12 and 200 random words up to length 150 | PROVED by Kind2 |
| a+b+c+d+e+ | agrees on all 97,655 nonempty words up to length 7 and 200 random words | PROVED by Kind2 |
| {a,b}\*d{b,c}\* | agrees on all 87,380 nonempty words up to length 8 and 200 random words | REFUTED by the run-length check: it accepts a^27355116 d a and rejects a^29900000 d c; Kind2 gives UNKNOWN after 600 s |
| Tomita 7 | DISAGREES: rejects 1000000 (`baaaaaa`), the shortest such word | outside the translation (the second selector's key is a numerical average) |

Both decoded programs that accept the empty word (Tomita 2 and Tomita 7) do so rightly; C-RASP
rejects it, so the comparison with a C-RASP reference leaves it out.

- **Tomita 7.** On 1^b 0^k with b >= 1, each 0 attends to the 1s, so the first aggregate is the
  one-hot vector of 1 there and that of BOS at BOS and at each 1. No position then has a
  noticeable share of 0, so every weight of the second selector at a 0 rounds to 1 and the second
  aggregate is the plain average (b + 1, 0, k)/(b + 1 + k). The logit of 0 is then
  (7(b + 1) - 3k)/(b + 1 + k), and the program forbids 0 after 1^b 0^k exactly when
  3k >= 7(b + 1): after 1 0^5 the logit is -1/7, so it forbids the 7th letter of 1000000.
  `decompiled_robustness.py` checks this in exact arithmetic with rounded weights for
  1 <= b <= 10 and k <= 30 (the logit is within 1e-11 of the formula); words that start with 0
  were not affected in our checks. Their saved transformer, run here in numpy from `model.safetensors`
  (no wrong next-symbol set in 11,830 prefixes of words of the language up to length 12), accepts
  1000000 and agrees with 0\*1\*0\*1\* on all 8,191 words up to length 12; its logit of 0 after
  1 0^k stays between 7.69 and 8.35 for k <= 150. So the error comes from the decompilation
  (the program with primitives), not from the transformer.
- **{a,b}\*d{b,c}\*.** One selector reads only the key token, with weights about 0.046 for a and
  344,600 for d: enough a's before the d outweigh it in the average. The run-length check decides
  words such as a^m d a at the ends of their runs: a^27355115 d a is rejected, a^27355116 d a is
  accepted. Their transformers have 152 learned positions, so only the program can be run on such
  words.
- **Reading errors.** Whatever the key vector of {a,b}\*d{b,c}\*, the logit of c after a^m d tends
  to P[a][c] + bias[c] = -3, so the program rejects a^m d c for all large m. At the 32 corners of
  the box of +-0.3 around the reading, the first wrong word a^m d x is a^m d a with m between
  23,543,538 and 31,780,619. For Tomita 7, the logit of 0 after 1 0^5 lies in [-0.148, -0.137] for
  every first selector within +-1 of the reading, and on 2,513 such selectors (the reading, the 512
  corners and 2,000 random points) every word up to length 7 but 1000000 gets the right verdict,
  with rounded and with unrounded weights (`../results/decompiled-robustness-20261228.json`).
