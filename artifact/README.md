# RASPV artifact

Artifact for the paper *Learning and Verifying Transformer Programs with
RASPV* (`paper/main-10p.tex`). It contains the source code of
RASPV, a Dockerfile with the pinned solvers, all benchmarks and reference
programs, the inputs of the route comparison, and the raw results of every
experiment in the paper together with the commands that produced them.

```sh
git submodule update --init                     # abc, kind2, aaltaf (not needed for the Zenodo archive)
bash artifact/route_inputs.sh unpack            # inputs of Fig. 2 (only needed to rerun it)
docker build -f artifact/Dockerfile -t raspv .  # 20 minutes to 2 hours, mostly downloads
docker run --rm -it raspv bash artifact/smoke.sh
```

The smoke test (about one minute) runs the CLI tests, asks every included solver
a question with a known answer, learns and verifies a small program, and finally
runs `benchmarks/paper_claims.py`, which recomputes every number of the paper's
evaluation from the recorded results (see below). It prints `smoke test passed`.

## Checking the paper's numbers (minutes)

```sh
python3 benchmarks/paper_claims.py --verbose
```

recomputes, from the raw results in this repository and without running a
solver, every number that Section 4 states (and the abstract, introduction,
Example 3 and conclusions repeat): the benchmark counts, the decided counts,
times and per-family claims of Fig. 2, the C-RASP reference results, every cell
of Tables 1 and 2, the accuracy, testing-baseline and ablation claims of
"Results of Synthesis", and the macros in `paper/learning-numbers.tex`. Each
claim also names the phrase of `paper/main-10p.tex` that states it, so the check
fails if the paper and the results drift apart. It also regenerates
`paper/routes-cactus.tex` (Fig. 2) and `paper/learning-numbers.tex` and compares
them with the files the paper includes. It needs only Python 3.10 and runs
outside the image too.

## Where each result comes from

In the second column, `results/` is short for `benchmarks/learning/results/`;
commands run from the repository root. Every results folder
holds the exact commands of its run (`COMMANDS.sh` or `COMMANDS-*.md`); they
start with `cd $HOME/work/cav27`, the authors' checkout, so run their commands
from the repository root instead (`/raspv` in the image). They call the tool by its
former name, `./rasp`; use `./raspv` instead. Times
are from the paper's machine (4-core Intel laptop, four processes in parallel,
thermally throttled), so they are indicative.

| Paper | Recorded results | Command to rerun | Time |
| --- | --- | --- | --- |
| Sect. 4, Benchmarks | `brasp/results/figure2_rerun_20261117/instances.tsv`, `benchmarks/learning/{flare,classic}/manifest.json`, `benchmarks/learning/reference/`, `benchmarks/literature/{programs,data}/` (Expressivity and Subregular; Subregular is defined in `benchmarks/literature/subregular.py`) | FLaRe: `python3 benchmarks/learning/fetch_flare.py`; Classic: `python3 benchmarks/learning/make_classic.py --check`; Expressivity and Subregular: `python3 benchmarks/literature/generate.py` (done in the image), `python3 benchmarks/literature/make_programs.py` and `python3 benchmarks/literature/check.py` (every reference program agrees with its ground truth on every dataset word) | minutes |
| Fig. 2 (B-RASP routes, 102 instances) | `brasp/results/figure2_rerun_20261117/<route>/rep{1,2,3}.jsonl`, `summary.md`, `machine*.txt` | `bash artifact/route_inputs.sh unpack`, then `cd brasp && bash scripts/rerun_figure2.sh results/figure2_rerun` and `python3 paper/make-routes-cactus.py brasp/results/figure2_rerun /tmp/routes-cactus.tex`. `LIMIT=10 REPS=1` gives a sample. The `lisa` route needs Lisa (not in the image; use `ENGINES="direct-abc elim-abc direct-nusmv circuit-nusmv-kind aalta elim-nusmv-bdd elim-nusmv-bmc"`) | 1-2 days |
| Sect. 4, B-RASP route cross-check (297 pairs of a learned program and its reference) | `results/brasp-routes-20261221/{routes.jsonl,pairs.json}` | step 2 of `results/crosscheck-20261221/COMMANDS.sh` (`python3 benchmarks/learning/crosscheck_brasp_routes.py --all-sets --out results/brasp-routes-20261221`) | ~30 min |
| Sect. 4 and Table 1, C-RASP families (132 instances, last column) | `benchmarks/literature/results/families-20261218/{results.jsonl,summary.md}` | `bash benchmarks/literature/results/families-20261218/COMMANDS.sh` (`benchmarks/literature/crasp_families.py`, 300 s per check; larger $k$ are skipped after the first undecided instance of a series) | ~6 h |
| Table 1 (C-RASP routes, 394 checks) | FLaRe and Classic: `results/chc-20261209/{learned,synth}.jsonl` (see its `README`); final programs on Expressivity and Subregular: `results/synth-20261218/chc/synth.jsonl`, `results/synth-20261220/chc/synth.jsonl`; their round-1 programs: `benchmarks/literature/results/learning-20261218/chc-all/`, `learning-20261220/chc-all/` | `python3 benchmarks/learning/verify_chc.py --sweep benchmarks/learning/results/nopast-20261203 --synth benchmarks/learning/results/synth-20261209 --out benchmarks/learning/results/chc-20261209 --routes eldarica z3 kind2-ts kind2`, stage 3 of `results/synth-20261218/COMMANDS.sh` and `results/synth-20261220/COMMANDS.sh`, and step 1 of `results/crosscheck-20261221/COMMANDS.sh`; then `python3 benchmarks/learning/crasp_routes_table.py --all-sets` | ~3 h |
| Table 2, round 1, FLaRe and Classic | B-RASP `results/full-20261127/`, C-RASP `results/nopast-20261203/`; Kind2 UNKNOWNs decided by `results/chc-20261209/learned.jsonl` | `run_flare.py` as in each folder's `COMMANDS.sh` | B: ~12 process-hours; C: a few hours |
| Table 2, round 1, Expressivity | `benchmarks/literature/results/learning-20261218/learning.jsonl` (the 24 Expressivity languages with a reference program; the 11 languages that Classic also contains are counted once, in Classic, see `duplicates()` in `benchmarks/paper_claims.py`); Kind2 UNKNOWNs: `learning-20261218/chc/` and `chc-recheck/` | `benchmarks/literature/results/learning-20261218/COMMANDS.sh` | ~3 h |
| Table 2, round 1, Subregular | `benchmarks/literature/results/learning-20261220/learning.jsonl`; Kind2 UNKNOWNs: `learning-20261220/chc/` | `benchmarks/literature/results/learning-20261220/COMMANDS.sh` | ~5 h |
| Table 2, Final, CE (with counterexamples) | FLaRe and Classic: B-RASP `results/synth-20261128/{flare,classic}.brasp.jsonl`, C-RASP `results/synth-20261209/`, UNKNOWN finals decided by `results/chc-20261209/synth.jsonl`; Expressivity: `results/synth-20261218/` (with `chc/`); Subregular: `results/synth-20261220/` (with `chc/`). 20 minutes per run, 120 s per check | `run_synthesize.py` as in `results/synth-20261128/COMMANDS.sh` (B-RASP on FLaRe and Classic; its larger limits were never reached: longest run 187 s), stage 1 of `results/synth-20261209/COMMANDS.sh` (C-RASP on FLaRe and Classic), stages 1 and 3 of `results/synth-20261218/COMMANDS.sh` and `results/synth-20261220/COMMANDS.sh` | FLaRe and Classic: a few hours; Expressivity and Subregular: ~8 h each |
| Table 2, Final, Seed (restarts only) | FLaRe and Classic: B-RASP `results/ablation-reseed-20261208/*.brasp.jsonl`, C-RASP `results/ablation-reseed-20261209/*.jsonl` (UNKNOWN finals: its `chc/`); Expressivity: `results/ablation-reseed-20261218/`; Subregular: `results/ablation-reseed-20261220/` (UNKNOWN finals: their `chc/`) | stage 1 of `results/ablation-reseed-20261208/COMMANDS.sh` (B-RASP), stages 2 and 3 of `results/synth-20261209/COMMANDS.sh` (C-RASP), stages 2 and 3 of `results/synth-20261218/COMMANDS.sh` and `results/synth-20261220/COMMANDS.sh` | FLaRe and Classic: ~2 h; Expressivity and Subregular: ~5 h each |
| Results of Synthesis: testing baseline (80 of 86 found up to length 10) | `results/shortest-errors-20261208.jsonl` (FLaRe, Classic), `benchmarks/literature/results/learning-20261218/{witness_lengths,horn-witnesses}.jsonl` (Expressivity), `learning-20261220/witness_lengths.jsonl` (Subregular) | `python3 benchmarks/learning/shortest_errors.py --out benchmarks/learning/results/shortest-errors.jsonl` (stage 2 of the ablation's `COMMANDS.sh`); `witness_lengths.py` and the evaluator checks as in the `COMMANDS.sh` of `learning-20261218` and `learning-20261220` | minutes |
| Results of Synthesis: bugs found by cross-checking | `brasp/results/uhat_empty_word_audit.{md,csv}` (the B-RASP circuit route ignored the empty word: 25 wrong PROVED verdicts in 9,448 pairs). The second bug was in the C-RASP checker, which read a Kind2 run without an answer (timeout, unknown) as a proof; both were fixed in commit eb64d2a, with regression tests (`VerificationModelSuite`, `VerifyVerdictTest`, `test_kind2_verdicts.py`). The five wrong reference programs are described in `benchmarks/learning/reference/classic/README.md` | none: the audited programs came from earlier experiments that the artifact no longer contains (`brasp/scripts/uhat_empty_word_audit.py` is kept for reference) | - |
| Example 3 (Dyck-1, C-RASP) | `results/nopast-20261203/` (seed 1), `results/shortest-errors-20261208.jsonl` | the session in Example 3, with `dyck/train.csv` = the first 300 nonempty words of `benchmarks/learning/classic/dyck-1/train.csv`, `dyck/test.csv` = its nonempty test words (`grep -v '^[+-],$'`; C-RASP is defined on nonempty words) and `dyck-ref.crasp` = `benchmarks/learning/reference/classic/dyck-1.crasp` | ~1 min |
| Macros `\LearnFitRefuted`, `\LearnFitWithRef`, `\LearnVerifyMedian`, `\SynthRuns` | `paper/learning-numbers.tex` | `python3 benchmarks/learning/summarize_paper.py --sweep benchmarks/learning/results/full-20261127 --crasp-sweep benchmarks/learning/results/nopast-20261203 --synth benchmarks/learning/results/synth-20261128/flare.brasp.jsonl benchmarks/learning/results/synth-20261128/classic.brasp.jsonl benchmarks/learning/results/synth-20261209 --chc benchmarks/learning/results/chc-20261209 --out paper` | seconds |

A rerun gives the same verdicts but not the same times, and the learners'
results depend on the machine only through timeouts.

## Pinned components

| Component | Version | Source |
| --- | --- | --- |
| ABC | submodule commit (`git -C abc rev-parse HEAD`) | github.com/berkeley-abc/abc |
| Kind2 | v3.0.0 release binary (same version as the `kind2/` submodule) | github.com/kind2-mc/kind2 |
| Eldarica | 2.1 release (`eldarica/eld`) | github.com/uuverifiers/eldarica |
| Z3 | 4.17.0, built from commit `51ae6eec` of 2026-03-04 (binary on `PATH`; used by Kind2 and the Horn-clause routes) | github.com/Z3Prover/z3 |
| Aalta (`aaltaf`) | submodule commit + `brasp/scripts/ltlf_solvers/aaltaf.patch` | github.com/lijwen2748/aaltaf |
| NuSMV | 2.7.1 linux64 release | nusmv.fbk.eu |
| Java / sbt / Lark / NumPy | OpenJDK 21 / sbt 1.12.0 / lark 1.3.1 / numpy 1.26.4 | apt / GitHub / PyPI |

The paper's Horn-clause and Kind2 numbers were measured on a Mac with a Z3 binary
built from the same commit; Z3 has no 4.17.0 release, so the image builds it from source.

Not in the image: Lisa, BLACK and Lydia (three of the ten routes of Fig. 2;
routes `lisa`, `black`, `lydia`). Their build
(`brasp/scripts/ltlf_solvers/install.sh`) targets macOS with Homebrew and needs
Spot, MONA, CUDD and a C++20 LLVM toolchain. Their recorded results are in
`brasp/results/figure2_rerun_20261117/{lisa,black,lydia}/`.

## Route inputs

The 102 inputs of Fig. 2 are generated B-RASP files of 194 MB, 100 of which
live in git-ignored `brasp/results/*/inputs/` folders. They ship as
`artifact/route-inputs.tar.gz` (19 MB) with SHA-256 sums in
`artifact/route-inputs.sha256`; `bash artifact/route_inputs.sh unpack` extracts
and checks them, `check` only checks them.

## Status

Built and smoke-tested on 2026-12-15 (Docker 28.0.1 on an Intel Mac, `linux/amd64`):
`docker build -f artifact/Dockerfile -t raspv .` produces a 3.22 GB image, and
`docker run --rm --network none raspv bash artifact/smoke.sh` passes all 25 checks
in about one minute, without network access. That build took 118 minutes, nearly
all of it sbt downloading the Scala dependencies (compiling and packaging took
about 2 minutes). Earlier builds took 17.5 minutes with the apt and sbt layers
already cached and 25-50 minutes from scratch, so the build time depends mostly
on the network; the prebuilt image avoids it. Only `linux/amd64` has been built; an
`arm64` image (e.g. for Apple silicon) has not been tested. **TODO:** deposit
the repository and the image (`docker save raspv | gzip`) on Zenodo for a DOI.

## License and third-party components

RASPV is released under the MIT License (`LICENSE` at the repository root); the
directory `crasp/` is under BSD-3-Clause (`crasp/LICENSE`). The image built
before `LICENSE` was added does not contain that file; the license applies all
the same. Third-party components keep their own licenses:

| Component | How it is obtained | License |
|---|---|---|
| ABC | git submodule `abc/` | UC Berkeley permissive license (`abc/copyright.txt`) |
| Kind2 | git submodule `kind2/` | Apache License 2.0 (`kind2/LICENSE.rst`) |
| Aalta | git submodule `aaltaf/` | GNU GPL v3 or later (`aaltaf/LICENCE`) |
| Eldarica 2.1 | downloaded by the Dockerfile | BSD-3-Clause (`eldarica/LICENSE`) |
| Z3 | built from source by the Dockerfile | MIT License (`LICENSE.txt` of the Z3 repository) |
| NuSMV 2.7.1 | downloaded by the Dockerfile | see upstream |
| Lisa, BLACK, Lydia | built separately, not in the image | see upstream |
