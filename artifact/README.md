# RASPV artifact

Artifact for the paper *RASPV: A Multi-Backend Verifier and Synthesizer for Transformer Programs*
(`paper/main-10p.tex`). It contains the source code of
RASPV, a Dockerfile with the pinned solvers, all benchmarks and reference
programs, the inputs of the route comparison, and the raw results of every
experiment in the paper together with the commands that produced them. The
archive on Zenodo adds the Docker image built from this Dockerfile; its README is
`artifact/ZENODO.md`, and `artifact/make_archive.sh` builds it (see "Depositing on
Zenodo" below).

```sh
git submodule update --init                     # abc, kind2, aaltaf (not needed for the Zenodo archive)
bash artifact/route_inputs.sh unpack            # inputs of Fig. 2 (only needed to rerun it)
docker build -f artifact/Dockerfile -t raspv .  # about 35 minutes, mostly compiling Z3 and ABC
docker run --rm -it raspv bash artifact/smoke.sh
```

The smoke test (about 2 minutes) runs the CLI tests, asks every included solver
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
outside the image too, after `python3 benchmarks/learning/make_classic.py` has
generated the Classic datasets, which git does not track (the image generates
them when it is built).

## Where each result comes from

In the second column, `results/` is short for `benchmarks/learning/results/`;
commands run from the repository root. Every results folder
holds the exact commands of its run (`COMMANDS.sh` or `COMMANDS-*.md`); they
start with `cd $HOME/work/cav27`, the authors' checkout, so run their commands
from the repository root instead; the image links `~/work/cav27` to `/raspv`. They call the
tool by its former name, `./rasp`; use `./raspv` instead.
`python3 artifact/compare.py` compares a rerun with these recorded results. Times
are from the paper's machine (4-core Intel laptop, four processes in parallel,
thermally throttled), except for Tables 1 and 2, Fig. 2c and the checks of learned programs,
which ran on a cluster (`benchmarks/learning/results/synth-20261222/cluster/`); they are
indicative.

| Paper | Recorded results | Command to rerun | Time |
| --- | --- | --- | --- |
| Sect. 4, Benchmarks | `brasp/results/figure2_rerun_20261117/instances.tsv`, `benchmarks/learning/{flare,classic}/manifest.json`, `benchmarks/learning/reference/`, `benchmarks/literature/{programs,data}/` (Expressivity and Subregular; Subregular is defined in `benchmarks/literature/subregular.py`) | FLaRe: `python3 benchmarks/learning/fetch_flare.py`; Classic: `python3 benchmarks/learning/make_classic.py --check`; Expressivity and Subregular: `python3 benchmarks/literature/generate.py` (done in the image), `python3 benchmarks/literature/make_programs.py` and `python3 benchmarks/literature/check.py` (every reference program agrees with its ground truth on every dataset word) | minutes |
| Fig. 2a,b (B-RASP routes, 102 instances) | `brasp/results/figure2_rerun_20261117/<route>/rep{1,2,3}.jsonl`, `summary.md`, `machine*.txt` | `bash artifact/route_inputs.sh unpack`, then `cd brasp && bash scripts/rerun_figure2.sh results/figure2_rerun` and `python3 paper/make-routes-cactus.py brasp/results/figure2_rerun /tmp/routes-cactus.tex`. `LIMIT=10 REPS=1` gives a sample. The `black`, `lisa` and `lydia` routes need solvers outside the image (see below); in the image use `ENGINES="direct-abc elim-abc direct-nusmv circuit-nusmv-kind aalta elim-nusmv-bdd elim-nusmv-bmc"` | 1-2 days |
| Sect. 4, sizes of the B-RASP encodings and use of leftmost attention | instances: `results/encoding-sizes-20261221/instances.jsonl`; learned programs: `results/encoding-sizes-20261222/{pairs,programs,leftmost}.jsonl` (the 328 pairs of the cross-check below) | `python3 benchmarks/encoding_sizes.py instances`, `python3 benchmarks/encoding_sizes.py pairs`, `python3 benchmarks/encoding_sizes.py leftmost`, then `python3 benchmarks/encoding_sizes.py summary` (builds the circuits that ABC receives on both routes; solves nothing) | ~1 h |
| Sect. 4, build times with the corrected encoder and parser (both routes, the 100 instances that some route decides) | `results/encoding-sizes-20261222/instances.jsonl` (with the SHA-256 of each circuit; cloud machine with 2 cores) | from the repository root `git apply brasp/*-fix-2026-12-22*.patch`, then `(cd brasp && sbt assembly)` and `python3 benchmarks/encoding_sizes.py instances` with `OUT` set to a new folder | ~15 min |
| Fig. 2c (synthesis runs proved within $k$ rounds) | the runs of Table 2 (below) | `python3 benchmarks/learning/synthesis_rounds.py` | seconds |
| Sect. 4, B-RASP route cross-check (328 pairs of a learned program and its reference) | `results/brasp-routes-20261222/{routes.jsonl,pairs.json}` | `python3 benchmarks/learning/crosscheck_brasp_routes.py --all-sets --out results/brasp-routes-20261222` (`results/synth-20261222/cluster/brasp-routes.sbatch`) | ~30 min |
| Sect. 4, Table 1: C-RASP families (132 instances), with and without the mined invariants | `benchmarks/learning/results/lemma-ablation-20261224/families/{lemmas,nolemmas}/*/results.jsonl` | `benchmarks/learning/results/lemma-ablation-20261224/lemma-ablation.sbatch` (`benchmarks/literature/crasp_families.py`, 300 s per check, one process per family and route; `RASPV_CHC_LEMMAS=0` turns the invariants off), then `python3 benchmarks/learning/lemma_ablation.py`. The earlier Mac run, `benchmarks/literature/results/families-20261218`, is no longer in the paper | ~1 h, 10 checks at a time |
| Sect. 4, C-RASP routes on the 639 checks of synthesis | round-1 programs of FLaRe and Classic: `results/crasp-round1-20261222/chc/learned.jsonl`; final programs: `results/synth-20261222/chc/synth.jsonl`; round-1 programs of Expressivity and Subregular: `benchmarks/literature/results/learning-20261222/chc-all/` | `results/synth-20261222/cluster/horn-excl.sbatch` (`verify_chc.py --sweep`, `--synth` and `--literature --all-literature`, all four routes, 120 s per check; one node of its own, about 8 cores per check), then `python3 benchmarks/learning/crasp_routes_table.py --all-sets`; without the mined invariants (right half of Table 1): the `chc-nolemmas/` and `chc-all-nolemmas/` folders next to these, from `lemma-ablation.sbatch` | ~35 min, 32 checks at a time |
| Table 2, round 1, FLaRe and Classic | B-RASP `results/full-20261127/`, C-RASP `results/crasp-round1-20261222/`; Kind2 UNKNOWNs decided by `results/crasp-round1-20261222/chc/learned.jsonl` | B-RASP: `run_flare.py` as in `full-20261127/COMMANDS.sh`; C-RASP: stage 2 of `results/synth-20261222/COMMANDS.sh` (`cluster/round1.sbatch`) | B: ~12 process-hours; C: ~2.5 h |
| Table 2, round 1, Expressivity | B-RASP `benchmarks/literature/results/learning-20261218/learning.jsonl`, C-RASP `benchmarks/literature/results/learning-20261222/learning.jsonl` (the Expressivity languages with a reference program; the 11 languages that Classic also contains are counted once, in Classic, see `duplicates()` in `benchmarks/paper_claims.py`); Kind2 UNKNOWNs: `learning-20261222/chc/` | B-RASP: `benchmarks/literature/results/learning-20261218/COMMANDS.sh`; C-RASP: stage 2 of `results/synth-20261222/COMMANDS.sh` | B: ~3 h; C (with Subregular): ~35 min |
| Table 2, round 1, Subregular | B-RASP `benchmarks/literature/results/learning-20261220/learning.jsonl`, C-RASP `benchmarks/literature/results/learning-20261222/learning.jsonl`; Kind2 UNKNOWNs: `learning-20261222/chc/` | B-RASP: `benchmarks/literature/results/learning-20261220/COMMANDS.sh`; C-RASP: as for Expressivity | B: ~5 h |
| Table 2, CEGIS (with counterexamples) | `results/synth-20261222/<set>.<learner>.<language>.jsonl` and `programs/`, all four sets; UNKNOWN finals decided by `results/synth-20261222/chc/synth.jsonl`. 20 minutes per run (never reached), 120 s per check | stage 1 of `results/synth-20261222/COMMANDS.sh`, run on a cluster (AMD EPYC 7662, 2 cores per run) as `cluster/synth.sbatch` (one Slurm task per line of `JOBS`) | 48 process-hours for both arms; longest run 9 min |
| Table 2, Restart (restarts only) | `results/ablation-reseed-20261222/` (same layout); UNKNOWN finals: its `chc/` | as CEGIS, with `--no-counterexamples` (the `seed` lines of `JOBS`) | see CEGIS |
| Results of Synthesis: testing baseline (91 of 93 found up to length 10) | `results/shortest-errors-20261222.jsonl` (FLaRe, Classic), `benchmarks/literature/results/learning-20261218/witness_lengths.jsonl` and `learning-20261220/witness_lengths.jsonl` (B-RASP), `learning-20261222/{witness_lengths,horn-witnesses}.jsonl` (C-RASP) | `python3 benchmarks/learning/shortest_errors.py --brasp-sweep benchmarks/learning/results/full-20261127 --crasp-sweep benchmarks/learning/results/crasp-round1-20261222 --out benchmarks/learning/results/shortest-errors-20261222.jsonl` (`cluster/extras.sbatch`); `witness_lengths.py` as in `cluster/horn-excl.sbatch`; the evaluator checks in `learning-20261222/COMMANDS.sh` | minutes |
| Results of Synthesis: bugs found by cross-checking | `brasp/results/uhat_empty_word_audit.{md,csv}` (the B-RASP circuit route ignored the empty word: 25 wrong PROVED verdicts in 9,448 pairs). The second bug was in the C-RASP checker, which read a Kind2 run without an answer (timeout, unknown) as a proof; both were fixed in commit eb64d2a, with regression tests (`VerificationModelSuite`, `VerifyVerdictTest`, `test_kind2_verdicts.py`). The five wrong reference programs are described in `benchmarks/learning/reference/classic/README.md` | none: the audited programs came from earlier experiments that the artifact no longer contains (`brasp/scripts/uhat_empty_word_audit.py` is kept for reference) | - |
| Results of Synthesis: compiled transformers (the 480 C-RASP programs of round 1) | `results/compile-check-20261222.jsonl` | `python3 benchmarks/learning/compile_check.py --out benchmarks/learning/results/compile-check-20261222.jsonl` (six programs ran with `--check-length 4`; `cluster/extras.sbatch`) | ~40 min with 4 jobs |
| Example 3 (Dyck-1, C-RASP) | `results/crasp-round1-20261222/` (seed 1; the same program as in the earlier `nopast-20261203`), `results/shortest-errors-20261222.jsonl` | the session of Example 3, with `dyck/train.csv` = the first 300 nonempty words of `benchmarks/learning/classic/dyck-1/train.csv`, `dyck/test.csv` = its nonempty test words (`grep -v '^[+-],$'`; C-RASP is defined on nonempty words) and `dyck-ref.crasp` = `benchmarks/learning/reference/classic/dyck-1.crasp` | ~1 min |
| Macros `\LearnFitRefuted`, `\LearnFitWithRef`, `\LearnVerifyMedian`, `\SynthRuns` | `paper/learning-numbers.tex` | `python3 benchmarks/learning/summarize_paper.py --sweep benchmarks/learning/results/full-20261127 --crasp-sweep benchmarks/learning/results/crasp-round1-20261222 --synth benchmarks/learning/results/synth-20261222/flare.*.jsonl benchmarks/learning/results/synth-20261222/classic.*.jsonl --chc benchmarks/learning/results/crasp-round1-20261222/chc --chc-synth benchmarks/learning/results/synth-20261222/chc/synth.jsonl --out paper` | seconds |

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

## LTLf solvers outside the image: BLACK, Lisa and Lydia

Three of the ten routes of Fig. 2 (`black`, `lisa`, `lydia`) call solvers that the image
does not contain: their builds need Spot, MONA, CUDD and a C++20 LLVM toolchain. In the
image these routes stop with an error; their recorded results are in
`brasp/results/figure2_rerun_20261117/{black,lisa,lydia}/`, and `paper_claims.py` checks
the paper against them. To rerun them, build the solvers on macOS with
`brasp/scripts/ltlf_solvers/install.sh`, which fetches every source at a pinned commit,
applies the local patches described in `brasp/scripts/ltlf_solvers/README.md` (each is
needed for correct emptiness answers) and installs `black`, `lisa` and `lydia-empty`
into `~/opt/ltlf-solvers/prefix/bin`, where `raspv` and the scripts look for them
(`--bin` overrides the directory). No `sudo` is needed.

```sh
brew install llvm cmake z3 graphviz spot autoconf automake libtool   # versions below
bash brasp/scripts/ltlf_solvers/install.sh
./raspv brasp verify empty brasp/examples/brasp/contains_ab.brasp --route lisa   # REFUTED
```

| Component | Version used for the paper | Source |
| --- | --- | --- |
| BLACK | commit `b3d373a`, Z3 backend only | github.com/black-sat/black |
| Lisa | commit `2501034` + `lisa.patch` | github.com/vardigroup/lisa |
| Lydia | commit `f036d62`, without Syft, with the driver `lydia_empty.cpp` | github.com/whitemech/lydia |
| MONA | commit `f00d139` (whitemech fork) | github.com/whitemech/MONA |
| CUDD | commit `5b9f842` (KavrakiLab fork) | github.com/KavrakiLab/cudd |
| fmt, nlohmann/json, hopscotch-map | commits `6d71f74`, `c41152e`, `2bdc14c` | GitHub |
| Bison, flex | 3.8.2, 2.6.4 (SHA-256 checked) | ftp.gnu.org, github.com/westes/flex |
| Homebrew packages | Spot 2.15.1, LLVM 22.1.1, Z3 4.15.4 (for BLACK), Graphviz 12.2.1, CMake 3.20.2 | brew.sh |

The script targets macOS. On Linux, its `brew --prefix` lines must point to the install
prefixes of LLVM, Z3 and Graphviz, and Spot must be installed; we have not tested that build.

## Route inputs

The 102 inputs of Fig. 2 are generated B-RASP files of 194 MB, 100 of which
live in git-ignored `brasp/results/*/inputs/` folders. They ship as
`artifact/route-inputs.tar.gz` (19 MB) with SHA-256 sums in
`artifact/route-inputs.sha256`; `bash artifact/route_inputs.sh unpack` extracts
and checks them, `check` only checks them.

## Status

Built and tested on 2026-12-21 with Docker 28.0.1 on the paper's Intel Mac (`linux/amd64`).
The image `raspv:cav27` is 2.8 GB, or 1.2 GB as `raspv-image.tar.gz`. Building it with an
empty cache took about 35 minutes: 20 minutes to compile Z3 and 6 minutes to compile ABC.
The solvers are built before `COPY . /raspv`, so a rebuild after a change to RASPV takes
about 3 minutes. `docker run --rm --network none raspv:cav27 bash artifact/smoke.sh`
passes all 25 checks in about 2 minutes without network access. Short runs of steps 3 to 6
of `artifact/ZENODO.md` also work offline. Only `linux/amd64` has been built; an `arm64`
image, e.g. for Apple silicon, has not been tested.

## Depositing on Zenodo

`artifact/make_archive.sh` builds everything to upload, from the last commit:

```sh
IMAGE=raspv:cav27 DOI=10.5281/zenodo.NNNNNNN bash artifact/make_archive.sh
```

It writes `zenodo/raspv-cav27-artifact.zip`, the file for Zenodo and for the CAV artifact
submission, and prints its SHA-256. The zip holds `README.md` (`artifact/ZENODO.md`, which
follows the CAV 2027 template, with the commit, DOI, image size and smoke-test time filled
in), `LICENSE.txt`, `raspv-source.tar.gz` (the repository with the sources of its
submodules and the datasets that git does not track, checked against their manifests), the
Docker image built from exactly that source (`raspv-image.tar.gz`), the output of the smoke
test and of steps 1 and 2 of the README in that image (`reference-output/`), and
`SHA256SUMS`. The order of the steps:

1. On zenodo.org, start a new upload and choose *Reserve DOI*.
2. Put the DOI into the Data Availability statement of `paper/main-10p.tex`, and commit.
3. Run the command above with that DOI. With an empty Docker cache this takes about 50
   minutes; when the cache already holds the solvers, it takes about 15 minutes.
4. Upload the zip, with its `README.md` as the description. Use the title *RASPV: A
   Multi-Backend Verifier and Synthesizer for Transformer Programs (CAV 2027 artifact)*,
   upload type *Software* and license MIT, then publish. CAV's "Available" badge asks for
   the DOI of this version, not the concept DOI.

`SOURCE=worktree` builds from the working tree, uncommitted changes included, for a test.

## License and third-party components

RASPV is released under the MIT License (`LICENSE` at the repository root); the
directory `crasp/` is under BSD-3-Clause (`crasp/LICENSE`). Third-party components keep their own licenses:

| Component | How it is obtained | License |
|---|---|---|
| ABC | git submodule `abc/` | UC Berkeley permissive license (`abc/copyright.txt`) |
| Kind2 | git submodule `kind2/` | Apache License 2.0 (`kind2/LICENSE.rst`) |
| Aalta | git submodule `aaltaf/` | GNU GPL v3 or later (`aaltaf/LICENCE`) |
| MiniSat | part of `aaltaf/` (`aaltaf/minisat/`) | MIT License (`aaltaf/minisat/LICENSE`) |
| Eldarica 2.1 | downloaded by the Dockerfile | BSD-3-Clause (`eldarica/LICENSE`) |
| Z3 | built from source by the Dockerfile | MIT License (`LICENSE.txt` of the Z3 repository) |
| NuSMV 2.7.1 | downloaded by the Dockerfile | see upstream |
| Lisa, BLACK, Lydia | built separately by `brasp/scripts/ltlf_solvers/install.sh`, not in the image | see upstream |
| FLaRe datasets | `benchmarks/learning/flare/`, converted by `benchmarks/learning/fetch_flare.py` from github.com/rycolab/flare; in the Zenodo archive and the image | MIT License (`benchmarks/learning/flare/LICENSE-FLaRe`) |
| RASP paper examples (Weiss et al.) | three test files in `cli/src/test/resources/variants/sequences/`, from github.com/tech-srl/RASP | MIT License (`LICENSE-RASP` in the same folder) |
| Mersenne Twister (`mt19937ar.c`, Nishimura and Matsumoto) | `cli/src/main/scala/raspv/util/PyRandom.scala` follows it | BSD-3-Clause (notice in the file) |
