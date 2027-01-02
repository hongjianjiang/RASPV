# RASPV artifact: reference for the results

Artifact for the CAV 2027 tool paper *RASPV: A Multi-Backend Verifier and Synthesizer for
Transformer Programs* (`paper/main.tex`).

**Reviewers should start with [`ZENODO.md`](ZENODO.md)**, which is the `README.md` of the
Zenodo archive. It has the requirements, the installation, the smoke test and nine steps that reproduce
the results, with their times. This file has the details: which recorded results stand behind
each part of the paper and how to rerun them in full, the versions of the components, the
licences, and how the archive is built.

From a checkout of the repository:

```sh
git submodule update --init                     # abc, kind2, aaltaf (not needed for the Zenodo archive)
bash artifact/route_inputs.sh unpack            # inputs of Fig. 2 (only needed to rerun it)
# put the Linux release of NuSMV 2.7.1 into artifact/downloads/ (see the README.md there)
docker build -f artifact/Dockerfile -t raspv .  # about 45 minutes, mostly compiling Z3 and ABC
docker run --rm --network none raspv bash artifact/smoke.sh                            # about 2 minutes
docker run --rm --network none raspv python3 benchmarks/paper_claims.py --verbose      # the numbers of the paper
```

`benchmarks/paper_claims.py` runs no solver. It recomputes the numbers of the evaluation and of
App. B to D from the recorded results, and regenerates the tables, macros and Fig. 2 that
`paper/main.tex` includes. Each claim names the phrase of the paper that states it, so the check
fails if the paper and the results drift apart. Outside the image it needs Python 3.10 and the
datasets that git does not track (`benchmarks/learning/make_classic.py`,
`benchmarks/learning/fetch_flare.py` and `benchmarks/literature/generate.py` make them).

## Where each result comes from

Commands run from the repository root. In the second column, `results/` is short for
`benchmarks/learning/results/`, `drasp/` for `benchmarks/drasp/`, and `variants/` for
`benchmarks/variants/`. Every results folder holds the commands of its run (`COMMANDS.sh`,
`COMMANDS-*.md`, a `cluster/` folder or a `README.md`). Older ones start with
`cd $HOME/work/cav27`, the authors' checkout, which the image links to `/raspv`, and call the tool by its
former name, `./rasp`; use `./raspv` instead. `python3 artifact/compare.py` compares a rerun with the
recorded results.

Times are indicative. The paper's machine is a 4-core Intel laptop. These parts ran on a
cluster (AMD EPYC nodes, 2 cores per synthesis run): Table 2, all columns of Table 3, Fig. 2c, the checks
of learned programs, the check of Table 4, the direct verification of the 1,764 programs, and Table 7.

| Paper | Recorded results | Command to rerun | Time |
| --- | --- | --- | --- |
| Sect. 4, Benchmarks | `brasp/results/figure2_rerun_20261117/instances.tsv`, `benchmarks/learning/{flare,classic}/manifest.json`, `benchmarks/learning/reference/`, `benchmarks/literature/{programs,data}/` (Expressivity and Subregular; Subregular is defined in `benchmarks/literature/subregular.py`) | FLaRe: `python3 benchmarks/learning/fetch_flare.py`; Classic: `python3 benchmarks/learning/make_classic.py --check`; Expressivity and Subregular: `python3 benchmarks/literature/generate.py` (done in the image), `python3 benchmarks/literature/make_programs.py` and `python3 benchmarks/literature/check.py` (every reference program agrees with its ground truth on every dataset word) | minutes |
| Fig. 2a,b (B-RASP routes, 102 instances) | `brasp/results/figure2_rerun_20261117/<route>/rep{1,2,3}.jsonl`, `summary.md`, `machine*.txt` | `bash artifact/route_inputs.sh unpack`, then `cd brasp && bash scripts/rerun_figure2.sh results/figure2_rerun` and `python3 paper/make-routes-cactus.py brasp/results/figure2_rerun /tmp/routes-cactus.tex`. `LIMIT=10 REPS=1` gives a sample. The `black`, `lisa` and `lydia` routes need solvers outside the image (see below); in the image use `ENGINES="direct-abc elim-abc direct-nusmv circuit-nusmv-kind aalta elim-nusmv-bdd elim-nusmv-bmc"` | 1-2 days |
| Sect. 4, sizes of the B-RASP encodings and use of leftmost attention | instances: `results/encoding-sizes-20261221/instances.jsonl`; learned programs: `results/encoding-sizes-20261222/{pairs,programs,leftmost}.jsonl` (the 328 pairs of the cross-check below) | `python3 benchmarks/encoding_sizes.py instances`, `python3 benchmarks/encoding_sizes.py pairs`, `python3 benchmarks/encoding_sizes.py leftmost`, then `python3 benchmarks/encoding_sizes.py summary` (builds the circuits that ABC receives on both routes; solves nothing) | ~1 h |
| Sect. 4, build times with the corrected encoder and parser (both routes, the 100 instances that some route decides) | `results/encoding-sizes-20261222/instances.jsonl` (with the SHA-256 of each circuit; cloud machine with 2 cores) | `python3 benchmarks/encoding_sizes.py instances` with `OUT` set to a new folder (the code already contains the corrections) | ~15 min |
| Fig. 2c (synthesis runs proved within $k$ rounds) | the runs of Table 3 (below) | `python3 benchmarks/learning/synthesis_rounds.py` | seconds |
| Sect. 4, B-RASP route cross-check (328 pairs of a learned program and its reference) | `results/brasp-routes-20261222/{routes.jsonl,pairs.json}` | `python3 benchmarks/learning/crosscheck_brasp_routes.py --all-sets --out results/brasp-routes-20261222` (`results/synth-20261222/cluster/brasp-routes.sbatch`) | ~30 min |
| Sect. 4, Table 2: C-RASP families (132 instances), with and without the mined invariants | `benchmarks/learning/results/lemma-ablation-20261224/families/{lemmas,nolemmas}/*/results.jsonl` | `benchmarks/learning/results/lemma-ablation-20261224/lemma-ablation.sbatch` (`benchmarks/literature/crasp_families.py`, 300 s per check, one process per family and route; `RASPV_CHC_LEMMAS=0` turns the invariants off), then `python3 benchmarks/learning/lemma_ablation.py`. The earlier Mac run, `benchmarks/literature/results/families-20261218`, is no longer in the paper | ~1 h, 10 checks at a time |
| Sect. 4, C-RASP routes on the 639 checks of synthesis | round-1 programs of FLaRe and Classic: `results/crasp-round1-20261222/chc/learned.jsonl`; final programs: `results/synth-20261222/chc/synth.jsonl`; round-1 programs of Expressivity and Subregular: `benchmarks/literature/results/learning-20261222/chc-all/` | `results/synth-20261222/cluster/horn-excl.sbatch` (`verify_chc.py --sweep`, `--synth` and `--literature --all-literature`, all four routes, 120 s per check; one node of its own, about 8 cores per check), then `python3 benchmarks/learning/crasp_routes_table.py --all-sets`; without the mined invariants (right half of Table 2): the `chc-nolemmas/` and `chc-all-nolemmas/` folders next to these, from `lemma-ablation.sbatch` | ~35 min, 32 checks at a time |
| Table 3, round 1, FLaRe and Classic | B-RASP `results/full-20261127/`, C-RASP `results/crasp-round1-20261222/`; Kind2 UNKNOWNs decided by `results/crasp-round1-20261222/chc/learned.jsonl` | B-RASP: `run_flare.py` as in `full-20261127/COMMANDS.sh`; C-RASP: stage 2 of `results/synth-20261222/COMMANDS.sh` (`cluster/round1.sbatch`) | B: ~12 process-hours; C: ~2.5 h |
| Table 3, round 1, Expressivity | B-RASP `benchmarks/literature/results/learning-20261218/learning.jsonl`, C-RASP `benchmarks/literature/results/learning-20261222/learning.jsonl` (the Expressivity languages with a reference program; the 11 languages that Classic also contains are counted once, in Classic, see `duplicates()` in `benchmarks/paper_claims.py`); Kind2 UNKNOWNs: `learning-20261222/chc/` | B-RASP: `benchmarks/literature/results/learning-20261218/COMMANDS.sh`; C-RASP: stage 2 of `results/synth-20261222/COMMANDS.sh` | B: ~3 h; C (with Subregular): ~35 min |
| Table 3, round 1, Subregular | B-RASP `benchmarks/literature/results/learning-20261220/learning.jsonl`, C-RASP `benchmarks/literature/results/learning-20261222/learning.jsonl`; Kind2 UNKNOWNs: `learning-20261222/chc/` | B-RASP: `benchmarks/literature/results/learning-20261220/COMMANDS.sh`; C-RASP: as for Expressivity | B: ~5 h |
| Table 3, CEGIS (with counterexamples) | `results/synth-20261222/<set>.<learner>.<language>.jsonl` and `programs/`, all four sets; UNKNOWN finals decided by `results/synth-20261222/chc/synth.jsonl`. 20 minutes per run (never reached), 120 s per check | stage 1 of `results/synth-20261222/COMMANDS.sh`, run on a cluster (AMD EPYC 7662, 2 cores per run) as `cluster/synth.sbatch` (one Slurm task per line of `JOBS`) | 48 process-hours for both arms; longest run 9 min |
| Table 3, Restart (restarts only) | `results/ablation-reseed-20261222/` (same layout); UNKNOWN finals: its `chc/` | as CEGIS, with `--no-counterexamples` (the `seed` lines of `JOBS`) | see CEGIS |
| Results of Synthesis: testing baseline (91 of 93 found up to length 10) | `results/shortest-errors-20261222.jsonl` (FLaRe, Classic), `benchmarks/literature/results/learning-20261218/witness_lengths.jsonl` and `learning-20261220/witness_lengths.jsonl` (B-RASP), `learning-20261222/{witness_lengths,horn-witnesses}.jsonl` (C-RASP) | `python3 benchmarks/learning/shortest_errors.py --brasp-sweep benchmarks/learning/results/full-20261127 --crasp-sweep benchmarks/learning/results/crasp-round1-20261222 --out benchmarks/learning/results/shortest-errors-20261222.jsonl` (`cluster/extras.sbatch`); `witness_lengths.py` as in `cluster/horn-excl.sbatch`; the evaluator checks in `learning-20261222/COMMANDS.sh` | minutes |
| Results of Synthesis: bugs found by cross-checking | `brasp/results/uhat_empty_word_audit.{md,csv}` (the B-RASP circuit route ignored the empty word: 25 wrong PROVED verdicts in 9,448 pairs). The second bug was in the C-RASP checker, which read a Kind2 run without an answer (timeout, unknown) as a proof; both were fixed in commit eb64d2a, with regression tests (`VerificationModelSuite`, `VerifyVerdictTest`, `test_kind2_verdicts.py`). The five wrong reference programs are described in `benchmarks/learning/reference/classic/README.md` | none: the audited programs came from earlier experiments that the artifact no longer contains (`brasp/scripts/uhat_empty_word_audit.py` is kept for reference) | - |
| Results of Synthesis: compiled transformers (the 480 C-RASP programs of round 1) | `results/compile-check-20261222.jsonl` | `python3 benchmarks/learning/compile_check.py --out benchmarks/learning/results/compile-check-20261222.jsonl` (six programs ran with `--check-length 4`; `cluster/extras.sbatch`) | ~40 min with 4 jobs |
| Example 4 (the session of Sect. 3, Dyck-1) | `results/crasp-round1-20261222/` (seed 1; the same program as in the earlier `nopast-20261203`), `results/shortest-errors-20261222.jsonl` | the session of Example 4, step 2 of `ZENODO.md`, with `dyck/train.csv` = the first 300 nonempty words of `benchmarks/learning/classic/dyck-1/train.csv`, `dyck/test.csv` = its nonempty test words (`grep -v '^[+-],$'`; C-RASP is defined on nonempty words) and `dyck-ref.crasp` = `benchmarks/learning/reference/classic/dyck-1.crasp` | ~1 min |
| Macros `\LearnFitRefuted`, `\LearnFitWithRef`, `\LearnVerifyMedian`, `\SynthRuns` | `paper/learning-numbers.tex` | `python3 benchmarks/learning/summarize_paper.py --sweep benchmarks/learning/results/full-20261127 --crasp-sweep benchmarks/learning/results/crasp-round1-20261222 --synth benchmarks/learning/results/synth-20261222/flare.*.jsonl benchmarks/learning/results/synth-20261222/classic.*.jsonl --chc benchmarks/learning/results/crasp-round1-20261222/chc --chc-synth benchmarks/learning/results/synth-20261222/chc/synth.jsonl --out paper` | seconds |
| Table 4 and its text: translations into D-RASP | `drasp/results/check-20261227.jsonl` | `python3 benchmarks/drasp/drasp_check.py -j 8` (cluster) | 30 min at most per program |
| Sect. 4: round trips through D-RASP (302) | `drasp/results/roundtrip-20261227.jsonl` | `python3 benchmarks/drasp/drasp_roundtrip.py -j 3` | ~25 min of solver time |
| Table 5: decompiled programs | `drasp/results/decompiled-20261228.jsonl`, `decompiled-robustness-20261228.json` | `python3 benchmarks/drasp/drasp_decompiled.py`, `python3 benchmarks/drasp/decompiled_robustness.py` | 12 min |
| Sect. 4: the trained transformer for Tomita 7 (optional) | `drasp/results/decompiled-transformer-20261228.json` | `python3 benchmarks/drasp/decompiled_transformer.py --models DIR`, with the saved models of Huang et al. | minutes |
| Sect. 4: D-RASP translations of C-RASP programs, verified directly (1,764) | `drasp/results/direct-20261228.jsonl`, `chc-build2-20261229/` | `python3 benchmarks/drasp/drasp_direct.py` (`direct-20261228.sbatch`); then `python3 benchmarks/drasp/drasp_horn.py --set A --route chc` (`chc-build2-20261229/horn.sbatch`; both on the cluster) | hours |
| App. B: D-RASP translations of B-RASP programs, verified directly (1,456) | `drasp/results/brasp-20270101/` | `python3 benchmarks/drasp/drasp_brasp.py`, see `README.md` there | hours |
| Table 3, D-RASP column (375 runs) | `drasp/results/synth-drasp-growing-cluster/` (`runs/`, and `after/` for the programs that the loop left undecided); the template learner: `synth-drasp-search-all-20261230/` | `cluster/synth.sbatch` in each folder (one Slurm task per line of `JOBS`) | 3 h and 21 h of runs |
| Sect. 4 and App. B: the 44 random languages (220 runs per setting) | `benchmarks/random_languages/`, `drasp/results/synth-drasp-growing-20261231/new44/` | `python3 benchmarks/random_languages/draw.py`, `python3 benchmarks/random_languages/check.py`, then `run.py` in the results folder (on a laptop) | hours |
| Sect. 4: D-RASP programs compiled into transformers (65) | `drasp/results/compile-20261228.jsonl` | `python3 benchmarks/drasp/drasp_compile.py -j 4` | 3 min |
| Sect. 4: programs compiled with Tracr (61) | `results/tracr-check-20261228.jsonl` | `python3 benchmarks/learning/tracr_check.py run --out OUT.jsonl` (`TRACR_PYTHON` names the Python with Tracr; set in the image) | ~25 min |
| Sect. 4: published Dyck programs (optional) | `variants/results/published-20261229/` | `COMMANDS.sh` there, with a clone of the authors' repository | up to 14 min per search |
| App. D, Table 6: published sequence programs (optional) | `variants/results/published-sequence-20261230/` | `COMMANDS.sh` there, with the same clone | minutes each |
| App. D: the Dyck programs of the original RASP paper (optional) | `variants/results/original-rasp-20261229/` | `COMMANDS.sh` there, with a clone of github.com/tech-srl/RASP | minutes |
| App. D: outputs on words of every length | `drasp/results/sequences-20270102/`, `variants/results/sequences-20270102/` | `python3 benchmarks/drasp/sequences/run.py OUT` and `python3 benchmarks/variants/sequences/run.py OUT`, each once more with `--planted` | ~55 min together |
| App. D, Table 7: synthesis in RASP, RASP-L and S-RASP (1,125 runs) | `variants/results/learn-seeds1-5-20261230/` | `cluster/synth.sbatch` there | 11 core-hours |
| App. D: learned Transformer Programs (12 languages) | `variants/results/learn-transformer-programs-20270101/` | `./raspv rasp synthesize --dialect transformer-program`, see `benchmarks/variants/README.md` | minutes |

A rerun gives the same verdicts, up to checks that end near a time limit. The learners are
seeded, but Kind2 may return another counterexample in each run, so a synthesis run can take other
rounds and end with another outcome (proved or undecided). Two recorded results of Z3
4.17.0 depend on its build, although the commit is the same:

- The proof of the D-RASP program for `dyck1-depth-3` with seed 1 (one of the 369 proved runs of
  Table 3) needs the Linux build. The macOS build gives no answer.
- The refutation of `most-frequent-huang` with a dropped weight by Spacer (App. D) was recorded with the
  macOS build. The Linux build gives no answer within 600 s. Kind2 refutes the program on both.

In the Zenodo archive, `~` replaces the authors' home folders in the recorded results, and checksums
of the changed files are adapted. The repository keeps the original files.

## Pinned components

| Component | Version | Source |
| --- | --- | --- |
| ABC | submodule commit (`git -C abc rev-parse HEAD`) | github.com/berkeley-abc/abc |
| Kind2 | v3.0.0 release binary (same version as the `kind2/` submodule) | github.com/kind2-mc/kind2 |
| Eldarica | 2.1 release (`eldarica/eld`) | github.com/uuverifiers/eldarica |
| Z3 | 4.17.0, built from commit `51ae6eec` of 2026-03-04 (binary on `PATH`; used by Kind2 and the Horn-clause routes) | github.com/Z3Prover/z3 |
| Aalta (`aaltaf`) | submodule commit + `brasp/scripts/ltlf_solvers/aaltaf.patch` | github.com/lijwen2748/aaltaf |
| NuSMV | 2.7.1 linux64 release | nusmv.fbk.eu |
| Tracr | commit `9ce2b8c`, with JAX 0.4.38, Haiku 0.0.13 and NumPy 2.1.3 in `/opt/tracr-venv` | github.com/google-deepmind/tracr |
| Java / sbt / Lark / NumPy | OpenJDK 21 / sbt 1.12.0 / lark 1.3.1 / numpy 1.26.4 | apt / GitHub / PyPI |

Z3 has no 4.17.0 release, so the image builds it from source. The runs on the Mac and on the
cluster used binaries of the same version.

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

Built and tested on 2027-01-02 with Docker 28.0.1 on the paper's Intel Mac (`linux/amd64`).
The image is 3.5 GB. ABC takes about 6 minutes to compile and Z3 took about 20; the solvers are
built before `COPY . /raspv`, so a rebuild after a change to RASPV takes about 5 minutes. The smoke test,
the unit tests, steps 1 to 4 of `ZENODO.md` and the commands of its section on your own programs ran in
the image without network access. Short versions of steps 5 to 8 ran
there too. Step 9 and the full steps 5 to 8 were not rerun in this image.

Only `linux/amd64` has been built. For `arm64`, the Dockerfile would have to fetch the `arm64` Linux
release of Kind2; the other solvers are built from source or run on Java, but we did not find an
`arm64` Linux release of NuSMV 2.7.1.

## Not in the archive

- BLACK, Lisa and Lydia (above).
- The published Transformer Programs of Friedman et al.
  (github.com/princeton-nlp/TransformerPrograms, commit `59970de`) and the models of Huang et
  al. (github.com/lacoco-lab/decompiling_transformers). Neither repository has a licence.
  Under "Optional parts", `ZENODO.md` has the commands that fetch and check them.

## Depositing on Zenodo

`artifact/make_archive.sh` builds everything to upload, from the last commit:

```sh
IMAGE=raspv:cav27 DOI=10.5281/zenodo.NNNNNNN bash artifact/make_archive.sh
```

It writes `zenodo/raspv-cav27-artifact.zip`, the file for Zenodo and for the CAV artifact
submission, and prints its SHA-256. The zip holds `README.md` (`artifact/ZENODO.md`, which
follows the CAV 2027 template, with the commit, DOI, image size and smoke-test time filled
in), `LICENSE.txt`, `raspv-source.tar.gz` (the repository with the sources of its
submodules and the datasets that git does not track, checked against their manifests; without
old patches, and with `~` for the authors' home folders), the
Docker image built from exactly that source (`raspv-image.tar.gz`), the output of the smoke
test, the unit tests and steps 1 and 2 of the README in that image (`reference-output/`), and
`SHA256SUMS`. The order of the steps:

0. If the NuSMV website refuses the download, put NuSMV into `artifact/downloads/` (see the `README.md`
   there). It goes into the image, not into the source archive.
1. On zenodo.org, start a new upload and choose *Reserve DOI*.
2. Put the DOI into the Data Availability statement of `paper/main.tex`, and commit.
3. Run the command above with that DOI. When the Docker cache already holds the solvers, this takes
   about 30 minutes; with an empty cache, about 30 minutes more.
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
| Tracr and its Python packages (JAX, Haiku, Chex, Abseil, NetworkX, einops, NumPy and what they need) | installed by the Dockerfile in `/opt/tracr-venv` | Tracr: Apache License 2.0 (`/opt/tracr-venv/licenses/LICENSE-tracr`); the packages: Apache 2.0, BSD or MIT (in their `*.dist-info` folders) |
| lark, NumPy | installed by the Dockerfile from PyPI | MIT; BSD-3-Clause |
| NuSMV 2.7.1 | release binary; the Dockerfile takes it from `artifact/downloads/` or downloads it | GNU LGPL 2.1 or later (notices in its files) |
| Lisa, BLACK, Lydia | built separately by `brasp/scripts/ltlf_solvers/install.sh`, not in the image | see upstream |
| FLaRe datasets | `benchmarks/learning/flare/`, converted by `benchmarks/learning/fetch_flare.py` from github.com/rycolab/flare; in the Zenodo archive and the image | MIT License (`benchmarks/learning/flare/LICENSE-FLaRe`) |
| D-RASP programs of Huang et al. | `benchmarks/drasp/decompiled/*.json`, and `majority-huang.json` and `most-frequent-huang.json` in `benchmarks/drasp/sequences/`; copied by hand from arXiv 2602.08857, with the matrices read from its figures | CC BY 4.0 (`benchmarks/drasp/decompiled/README.md`) |
| RASP paper examples (Weiss et al.) | test files in `cli/src/test/resources/variants/sequences/`, from github.com/tech-srl/RASP | MIT License (`LICENSE-RASP` in the same folder) |
| Mersenne Twister (`mt19937ar.c`, Nishimura and Matsumoto) | `cli/src/main/scala/raspv/util/PyRandom.scala` follows it | BSD-3-Clause (notice in the file) |
