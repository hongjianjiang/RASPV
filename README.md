# RASP learning and verification

Use `./raspv` to learn, evaluate, translate, and verify **B-RASP** and **C-RASP**
from this workspace. The two implementations retain their own Scala versions
and internal APIs. The shared command line is a Scala 3 project in `cli/`: it
holds the C-RASP translations (Lustre, Horn clauses, transformer weights), the
solver drivers and the command routing, and runs the brasp/crasp learners and
evaluators in JVMs of their own. `./raspv` builds `cli/target/scala-3.7.3/raspv.jar`
with sbt on first use and whenever a source under `cli/` changes.

Requirements: Java 21 and sbt. The tool needs no Python; the benchmark,
plotting and paper-check scripts under `benchmarks/` still use Python 3.11+
(with `lark>=1.3.1` and `numpy` for the scripts that import the Python C-RASP
package `crasp/rasp-translation`). The earlier Python command line stays
runnable as `python3 cli/rasp.py` with the same options.
Verification requires ABC for B-RASP, and Kind2 (with its SMT solver) or the
Horn-clause solvers Eldarica and Z3 for C-RASP.
No solver is required for learning or concrete evaluation.

```sh
./raspv --help
./raspv build all                 # optional: commands build automatically
./raspv brasp learn --help
./raspv crasp verify --help
```

Builds are cached under each project's `target/`. Changes to source or build
files trigger recompilation on the next Scala command. Build logs go to stderr;
program output and backend exit codes are not hidden by sbt. All user-supplied
input and output paths are relative to the caller's working directory. The
launcher itself can be invoked by absolute path from another directory.

## Learn from examples

Both languages accept the same dataset format: one `+,word` or `-,word` per
line, where `+,` and `-,` represent the empty word. Blank lines are ignored;
contradictory labels and unknown alphabet symbols are rejected.

```sh
./raspv brasp learn --data brasp/examples/synthesis/contains_a.csv \
  --alphabet a,b --out /tmp/contains_a.brasp --seed 42 --slots 3

./raspv crasp learn --data brasp/examples/synthesis/contains_a.csv \
  --alphabet a,b --out /tmp/contains_a.crasp --seed 42 --bools 4 --counts 3
```

Common options: `--seed`, `--iters` (per restart), `--restarts`, `--data`,
`--alphabet`, and `--out`. B-RASP also has `--slots`, `--depth`, `--tokens`
(for whitespace-separated symbols) and `--no-balanced` (count raw errors;
by default the search weights errors by class size, which avoids the
"reject everything" trap when distinct positives are rare). C-RASP uses `--bools` (auxiliary Boolean
rules excluding `Out`) and `--counts`; its dataset adapter supports
single-character alphabets and excludes the internal `rp(...)` primitive, which
is not supported by the text/Lustre front ends. Both save their best candidate on budget exhaustion.
A perfect sample fit is **not** a proof of equivalence.

## Evaluate and translate

```sh
./raspv brasp eval /tmp/contains_a.brasp ab
./raspv crasp eval /tmp/contains_a.crasp ab
./raspv brasp eval /tmp/contains_a.brasp ""
./raspv brasp translate /tmp/contains_a.brasp > /tmp/contains_a.ltl
./raspv crasp translate /tmp/contains_a.crasp > /tmp/contains_a.lus
```

`translate --to drasp` writes a D-RASP program instead, the language into which
Huang et al. (ICML 2026) decompile transformers, and checks it against the
evaluator; `drasp eval` runs it, and `drasp translate --to crasp` translates a
D-RASP program without `pos` and selectors back into C-RASP, which the C-RASP
routes then verify. D-RASP programs can also output a symbol at every position, which
`drasp verify outputs` and `drasp verify generates` check for words of every length.
See [`benchmarks/drasp/`](benchmarks/drasp/README.md).

```sh
./raspv crasp translate /tmp/contains_a.crasp --to drasp --out /tmp/contains_a.json
./raspv drasp eval /tmp/contains_a.json ab
./raspv drasp translate /tmp/contains_a.json --to crasp --out /tmp/back.crasp
./raspv crasp verify equivalent /tmp/contains_a.crasp /tmp/back.crasp
```

## RASP, Transformer Programs, RASP-L and S-RASP

`./raspv rasp` reads programs in four more languages (the original RASP of Weiss et al.,
Friedman et al.'s Transformer Programs, RASP-L, and S-RASP), translates them into C-RASP and verifies them there, also against
programs in another language. See [`benchmarks/variants/`](benchmarks/variants/README.md).

```sh
./raspv rasp verify equivalent benchmarks/variants/rasp-l/dyck-1.py benchmarks/learning/reference/classic/dyck-1.crasp
```

Without `--route`, `rasp verify` and `rasp synthesize` ask Eldarica and Z3 (`chc`), while `crasp verify` and
`drasp verify` ask Kind2. `rasp verify` goes to Kind2 by itself for the few programs that only Kind2 can read.

With `--outputs sequence` it compares the outputs at every position: on words of every length for programs that
read only earlier letters, and with `--max-length N` on every word up to N letters, also for programs that look
ahead, such as sorting.

`rasp synthesize` learns RASP, RASP-L, S-RASP and C-RASP programs and Transformer Programs from labelled words and verifies them against
a reference, with counterexamples as in the synthesis for B-RASP and C-RASP:

```sh
./raspv rasp synthesize --dialect rasp-l --data benchmarks/learning/classic/dyck-1/train.csv --alphabet a,b \
    --reference benchmarks/learning/reference/classic/dyck-1.crasp --out /tmp/dyck.py
```

## Compile to transformers

`compile` turns a program into transformer weights and compares the transformer
with the evaluator on every word up to `--check-length` and on random longer words:

```sh
./raspv crasp compile /tmp/contains_a.crasp --out /tmp/contains_a.npz                 # Yang and Chiang
./raspv crasp compile /tmp/contains_a.crasp --backend tracr --out /tmp/tracr.npz      # Tracr
./raspv brasp compile /tmp/contains_a.brasp --max-length 10 --out /tmp/tracr.npz      # Tracr
./raspv brasp translate /tmp/contains_a.brasp --to tracr                              # the RASP program
python3 cli/tracr/raspv_tracr.py run /tmp/tracr.npz ab bb                             # run saved weights (NumPy)
```

The `tracr` backend translates the program into RASP and compiles it with
[Tracr](https://github.com/google-deepmind/tracr) (Lindner et al., NeurIPS 2023).
It is the only backend for B-RASP; for C-RASP the default is `yang-chiang`, whose
transformers read words of every length. A Tracr transformer reads words of 1 to
`--max-length` letters (default 10) and grows with that length; the answer for the
empty word is stored beside the weights. The transformers are causal. `AGREES`
means agreement on the checked words; a proof with `verify` covers the program.
Tracr needs its own Python environment, which `--python` or `TRACR_PYTHON` names:

```sh
git clone https://github.com/google-deepmind/tracr
git -C tracr checkout 9ce2b8c82b6ba10e62e86cf6f390e7536d4fd2cd
python3.12 -m venv tracr-venv
tracr-venv/bin/pip install jax==0.4.38 jaxlib==0.4.38 dm-haiku==0.0.13 numpy==2.1.3 networkx==3.7 absl-py==2.5.1 chex==0.1.90 einops==0.8.2
tracr-venv/bin/pip install --no-deps ./tracr
export TRACR_PYTHON=$PWD/tracr-venv/bin/python
```

[`benchmarks/learning/tracr_check.py`](benchmarks/learning/tracr_check.py) compiles
the Classic references and learned programs this way.

D-RASP programs have a compiler of their own, without Tracr:

```sh
./raspv crasp translate /tmp/contains_a.crasp --to drasp --max-length 10 --out /tmp/contains_a.json
./raspv drasp compile /tmp/contains_a.json --max-length 10 --out /tmp/drasp.npz
python3 cli/drasp/run_transformer.py /tmp/drasp.npz ab bb                             # run saved weights (NumPy)
```

It compares the transformer with the D-RASP interpreter; see
[`benchmarks/drasp/README.md`](benchmarks/drasp/README.md#compile-to-transformers).

## Score and benchmarks

To measure accuracy on a whole dataset (same `+,word` format; one JVM start),
use `score`, which reports overall and per-length accuracy (`--json` for
machine-readable output):

```sh
./raspv brasp score /tmp/contains_a.brasp brasp/examples/synthesis/contains_a.csv
```

Learning benchmarks (FLaRe) live in [`benchmarks/learning/`](benchmarks/learning/README.md).
Further languages from the literature (Tomita, Bhattamishra et al. 2020, Dyck
variants, Dwyer specification patterns, subregular classes), with datasets and
checked B-RASP/C-RASP reference programs, live in
[`benchmarks/literature/`](benchmarks/literature/README.md).

C-RASP `eval`, `score` and `translate` accept `--output-rule NAME` (default `Out`).
Evaluation uses each learner's existing semantics: B-RASP inserts BOS and can
accept the empty word; C-RASP uses `classifyWith` at the last ordinary position,
adds no EOS, and rejects the empty word. Its formal Lustre translation retains
the existing end-of-stream property semantics. B-RASP translation also keeps
its existing automatic `.ltl` copy under `brasp/ltl/`.

## Verify

B-RASP compiles the bad language to a direct summary circuit and runs ABC PDR.
For `empty`, the bad language is the input; for `subset`, it is left minus
right; for `equivalent`, it is their symmetric difference.
The empty word is decided first with the B-RASP evaluator, on every route,
because the summary circuit only samples nonempty words. A bad language that
contains the empty word is reported REFUTED with witness the empty word
before any backend runs. Pass `--nonempty` to compare nonempty words only.

`--route` picks how the bad language's emptiness is decided (all three
relations work with every route):

| `--route` | Pipeline | Needs |
| --- | --- | --- |
| `circuit` (default) | B-RASP → 2LTL → direct summary circuit → ABC | ABC |
| `direct-support`, `direct-realizable` | 2LTL → direct circuit variants → ABC | ABC |
| `one-variable`, `one-variable-shared`, `one-variable-realizable` | 2LTL → one-variable LTL → circuit → ABC | ABC |
| `aalta`, `lydia`, `lisa`, `black` | 2LTL → one-variable LTLf → LTLf solver | the solver (see below) |
| `nusmv-bdd`, `nusmv-bmc` | 2LTL → one-variable LTL → NuSMV | NuSMV |
| `nusmv-circuit-bdd`, `nusmv-circuit-kind` | 2LTL → direct summary circuit → NuSMV (BDD reachability / SAT k-induction) | NuSMV |

`nusmv-bmc` is bounded: it can refute but never prove, so a true property
reports UNKNOWN. On REFUTED, `aalta` prints a replayed witness word to
stderr. Solver routes call the drivers in `brasp/scripts/` with the
assembly jar, which the CLI rebuilds when sources change.

```sh
./raspv brasp verify equivalent A.brasp B.brasp --route aalta
./raspv brasp verify empty prog.brasp --route nusmv-bdd
./raspv brasp verify empty brasp/examples/brasp/contains_ab.brasp --abc /path/to/abc
./raspv brasp verify equivalent reference.brasp learned.brasp --abc /path/to/abc
./raspv brasp verify subset candidate.brasp specification.brasp --abc /path/to/abc

./raspv crasp verify equivalent reference.crasp learned.crasp --kind2 /path/to/kind2
./raspv crasp verify subset candidate.crasp specification.crasp --config kind2.toml
./raspv crasp verify check reference.crasp --output-rule Out --kind2 /path/to/kind2

./raspv crasp verify equivalent reference.crasp learned.crasp --route chc
./raspv crasp verify subset candidate.crasp specification.crasp --route eldarica
./raspv crasp synthesize ... --route chc
```

C-RASP has two encodings. `--route kind2` (the default of `crasp`) translates to Lustre
and runs Kind2. `--route chc` encodes the relation as constrained Horn
clauses (`crasp/rasp-translation/rasptranslation/chc.py`): one invariant over
the lockstep product of the two programs (length, symbol counts, the other
prefix counts, and the last values of windowed bodies), so `sat` means an
inductive invariant exists (PROVED) and `unsat` means REFUTED. It runs
Eldarica and Z3 (Spacer) side by side and takes the first answer;
`--route eldarica` and `--route z3` use one solver. On REFUTED the CLI
prints a counterexample word, read off Eldarica's derivation or found by
searching short words. Programs whose rules depend on themselves at the same
position are rejected; dependencies through earlier positions (`#<`) are fine.

C-RASP uses the existing Lustre translation API and reads explicit Kind2 XML
property answers. `check` means the chosen output is always true at end of
stream; `disjoint` is also available. Binary comparisons accept
`--output-rule` and `--other-output-rule`. The languages cannot be compared
across one another by this CLI. C-RASP comparison requires matching alphabets.

Set `ABC_BIN`, `KIND2_BIN`, `ELDARICA_BIN` or `Z3_BIN` instead of passing executable paths each time.
The CLI also automatically finds a workspace-local ABC at `abc/abc` and
Kind2 at `kind2/bin/kind2`.
ABC is included as a git submodule pinned to a tested commit. To build it:

```sh
git submodule update --init abc   # or clone with --recurse-submodules
make -C abc -j4 ABC_USE_NO_READLINE=1
```

Kind2 is likewise a git submodule pinned to release v3.0.0, and the CLI
automatically finds `kind2/bin/kind2`. Building it needs OPAM (OCaml) and the
ZeroMQ C library; at run time it needs an SMT solver, Z3 by default, on `PATH`.

```sh
git submodule update --init kind2
opam install --deps-only ./kind2   # OCaml dependencies (may prompt for zmq)
make -C kind2                      # produces kind2/bin/kind2
```

Alternatively, copy a prebuilt Kind2 v3.0.0 binary (from the GitHub release)
to `kind2/bin/kind2`; that directory is git-ignored by the submodule.

Eldarica 2.1 (Horn-clause routes) is a Java jar; the CLI finds `eldarica/eld`
(git-ignored). Z3 is the one Kind2 uses.

```sh
curl -fsSLO https://github.com/uuverifiers/eldarica/releases/download/v2.1/eldarica-bin-2.1.zip
unzip eldarica-bin-2.1.zip && chmod +x eldarica/eld   # creates eldarica/
```

### Baseline solvers (B-RASP one-variable LTL route)

The paper's baselines translate B-RASP → 2LTL → one-variable LTL and hand the
formula to an off-the-shelf solver (`brasp/scripts/aalta_baseline.py`,
`nusmv_baseline.py`, `ltlf_solver_baseline.py`). Aalta is a git submodule;
its bundled MiniSat needs a two-line patch to compile with current clang:

```sh
git submodule update --init aaltaf
git -C aaltaf apply ../brasp/scripts/ltlf_solvers/aaltaf.patch
make -C aaltaf FLAG="-I./ -I./minisat/ -D __STDC_LIMIT_MACROS -D __STDC_FORMAT_MACROS -std=gnu++98 -w"
```

NuSMV 2.7.1 is a binary download (git-ignored) into `nusmv/`, which the
NuSMV scripts use when `NuSMV` is not on `PATH`:

```sh
curl -LO https://nusmv.fbk.eu/distrib/2.7.1/NuSMV-2.7.1-macos-universal.tar.xz
tar xf NuSMV-2.7.1-macos-universal.tar.xz && mkdir -p nusmv
cp -R NuSMV-2.7.1-macosx/* nusmv/
```

The macOS binary links MacPorts libraries under `/opt/local/lib`. Without
MacPorts, relink it to the system `libxml2`/`libedit` and Homebrew `gmp`:

```sh
for b in nusmv/bin/NuSMV nusmv/bin/ltl2smv; do
  install_name_tool -change /opt/local/lib/libxml2.2.dylib /usr/lib/libxml2.2.dylib \
    -change /opt/local/lib/libedit.0.dylib /usr/lib/libedit.3.dylib \
    -change /opt/local/lib/libgmp.10.dylib "$(brew --prefix gmp)/lib/libgmp.10.dylib" "$b"
  codesign -f -s - "$b"
done
```

A Kind2 config is TOML with `kind2_executable = "/path/to/kind2"`.
`--timeout SECONDS` defaults to 120 (B-RASP compilation and solving, excluding
build; C-RASP solving). Verdicts go to stdout; solver diagnostics, including
raw counterexamples, go to stderr. Absence of a counterexample is never treated
as a proof unless the backend explicitly reports one.

| Exit | Learning | Verification |
| --- | --- | --- |
| 0 | Fits all samples | PROVED |
| 1 | Input/build/runtime error | Input/build/compiler error |
| 2 | Budget exhausted with sample errors | REFUTED |
| 3 | — | UNKNOWN or timeout |

REFUTED means the property fails (exit code 2), UNKNOWN that the backend did not decide it.
Before 21 December 2026 the CLI printed `NOT PROVED` instead of `REFUTED`; the result files under
`benchmarks/` keep that label.

## Layout and existing workflows

| Location | Purpose |
| --- | --- |
| `rasp`, `cli/` | Shared launcher and command line (Scala 3; `cli/rasp.py` is the earlier Python version) |
| `brasp/src/main/scala/synthesis/` | B-RASP learner and verification circuit adapter |
| `crasp/src/main/scala/LS/` | Existing C-RASP local search and CEGIS |
| `crasp/src/main/scala/cli/` | Dataset learning and evaluation adapters |
| `crasp/rasp-translation/` | Python C-RASP parsing and translation, used by some benchmark scripts |
| `cli/src/test/` | CLI tests and the parity check against the Python translations |
| `tests/` | Regression tests of the Python CLI and the benchmark scripts |

Existing experiment runners, constraint learning, and optimization remain
available through their original entry points. See [C-RASP documentation](crasp/README.md)
and [B-RASP documentation](brasp/README.md) for those specialized workflows.
For verification through the current sources, use the shared CLI above;
some historical B-RASP benchmark scripts target an older translator interface.

```sh
(cd cli && sbt test)                  # command line; add the parity check below
python3 -m unittest discover -s tests -v
./raspv test all
```

The Scala C-RASP translations reproduce the Python ones byte for byte. To check
this on every `.crasp` file and every program pair of the paper's experiments,
write the Python outputs first; `sbt test` then compares. Six very large programs are left out, and
[`cli/golden/too-large.txt`](cli/golden/too-large.txt) names them and says why:

```sh
for k in 1 2 3 4; do   # in four parts at once, about six minutes
  PYTHONHASHSEED=0 python3 cli/golden/make_golden.py cli/target/golden-py $k/4 &
done; wait
(cd cli && sbt test)
```

## License

RASPV is released under the MIT License ([LICENSE](LICENSE)). The directory
`crasp/` is distributed under its own BSD-3-Clause license
([crasp/LICENSE](crasp/LICENSE)). Third-party solvers (the git submodules `abc/`,
`kind2/` and `aaltaf/`, and the solvers the Dockerfile downloads) keep their own
licenses; [artifact/README.md](artifact/README.md#license-and-third-party-components)
lists them.
