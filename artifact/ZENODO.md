# CAV 2027 Artifact: RASPV: A Multi-Backend Verifier and Synthesizer for Transformer Programs

Hongjian Jiang, Matthew Hague, Philipp Rümmer, Pascal Bergsträßer, Ryan Cotterell and
Anthony W. Lin. Artifact of the CAV 2027 tool paper of the same title.

RASPV learns, verifies and synthesizes transformer programs. It reads B-RASP, C-RASP and
D-RASP programs and four further kinds: the original RASP, RASP-L, S-RASP and the Transformer
Programs of Friedman et al. It compares a program with a reference on words of every length
by sending the question to a solver: ABC, NuSMV or an LTLf solver for B-RASP, and Kind2,
Eldarica or Z3 (its Spacer engine) for the others. It also translates B-RASP and C-RASP
programs to D-RASP and compiles programs into transformers.

The artifact contains RASPV with its solvers in a Docker image, the benchmarks with their
reference programs, the recorded results behind the paper with the commands that
produced them, and a script that recomputes the numbers of the evaluation from those results.

- Source repository: https://github.com/hongjianjiang/RASPV (commit @COMMIT@)
- DOI of this version: @DOI@

## Contents

| File | Contents |
| --- | --- |
| `README.md` | this file |
| `LICENSE.txt` | the MIT License of RASPV (third-party licenses below) |
| `raspv-image.tar.gz` | the Docker image `raspv:cav27` (`linux/amd64`, @IMAGE_SIZE@ loaded): RASPV, its solvers, the benchmarks and the recorded results in `/raspv` |
| `raspv-source.tar.gz` | the same files as source: the repository with its submodules (ABC, Kind2, Aalta) and the datasets that git does not track; build the image from it, or use RASPV without Docker. In the recorded results, `~` replaces the authors' home folders; nothing else in them was changed |
| `reference-output/` | the output of the smoke test, the unit tests and steps 1 and 2 below on our machine |
| `SHA256SUMS` | checksums of the files above |

## Requirements

- RAM: 8 GB for Docker (the B-RASP solvers are limited to 6 GB each, as in the paper);
  the smoke test and steps 1 to 4 need less than 4 GB.
- CPU cores: 2 or more (every command below runs one check at a time, but Kind2 runs its
  engines in parallel); the paper's machine had 4 (Intel Core i7-1068NG7, 16 GB), and the
  synthesis runs had 2 each on a cluster of AMD EPYC 7662 nodes.
- Internet: no. The image works with `--network none`; only building the image from
  source downloads packages.
- Disk: 10 GB: this archive (about 1.5 GB), its unpacked files (the same again), the loaded
  image (@IMAGE_SIZE@) and the results.
- Architecture: `x86_64`. There is no `arm64` image. Kind2 has an `arm64` Linux release, but we
  did not find one of NuSMV 2.7.1, and we have not tried to build the image for `arm64`. On Apple
  silicon, Docker Desktop can run the `amd64` image under emulation. We have not tested this,
  and it makes every time longer.
- Time: smoke test @SMOKE_TIME@; steps 1 and 2 about 2 minutes; steps 3 and 4 about
  1.5 hours; steps 5 to 8 about 6 hours; step 9 (everything) more than a week of
  single-process time.

## What this artifact reproduces

"Reproduced" means that the step runs the solvers or learners again, on the part that it
names. "Optional" means that the step needs files that are not in this archive.

| Paper element | Status | Step |
| --- | --- | --- |
| The numbers, tables and figures of Sect. 4 and of App. B to D, recomputed from the recorded results | Reproduced | 1 |
| The session in Sect. 3 (Example 4): learn, score and refute a C-RASP program for Dyck-1 | Reproduced | 2 |
| Table 4: translations into D-RASP | Reproduced on the reference programs of FLaRe and Classic; all programs in the full run | 3, 9 |
| Table 5: decompiled D-RASP programs | Reproduced | 3 |
| Sect. 4, trained transformer for Tomita 7 | Optional: needs the saved models of Huang et al. | 9 |
| Sect. 4 and App. B: D-RASP programs verified directly (1,764 translations of C-RASP and 1,456 of B-RASP programs) | Reproduced on 40 programs each | 3, 9 |
| App. D: outputs on words of every length | Reproduced: correct programs with Spacer, planted errors with Kind2; all solvers in the full run | 3, 4, 9 |
| Sect. 4: compiled D-RASP programs; transformers compiled with Tracr | Reproduced (all 65; 10 of 61) | 3, 9 |
| Table 3, D-RASP column | Reproduced on Classic (60 of 375 runs) | 3, 9 |
| Sect. 4 and App. B: 44 random languages | Reproduced with seed 1 (44 of 220 runs) | 3, 9 |
| Table 7: synthesis in RASP, RASP-L and S-RASP | Reproduced on Classic (180 of 1,125 runs) | 4, 9 |
| App. D: learned Transformer Programs | Reproduced for one language | 4, 9 |
| Sect. 4 and Table 6: published Transformer Programs | Optional: needs the repository of Friedman et al. | 9 |
| App. D: the Dyck programs of the original RASP paper | Optional: needs the repository of Weiss et al. | 9 |
| Fig. 2a,b: the routes with ABC on both circuits and with Aalta | Reproduced (one pass instead of three) | 5 |
| Fig. 2a: the four routes with NuSMV | Reproduced, only in the full run | 9 |
| Fig. 2b: the routes with BLACK, Lisa and Lydia | Not reproduced: the image does not contain these solvers (their build needs Spot, MONA, CUDD and a C++20 LLVM toolchain). `brasp/scripts/ltlf_solvers/install.sh` builds them on macOS, and step 1 checks the paper against their recorded results | – |
| Sect. 4: the B-RASP routes agree on 328 pairs of a learned program and its reference | Reproduced | 6 |
| Table 2: the C-RASP families | Reproduced for k ≤ 16 (60 of the 132 instances); all k in the full run | 7, 9 |
| Table 3, B-RASP and C-RASP columns, and Fig. 2c | Reproduced on Classic (105 of the 680 runs) | 8, 9 |
| Sect. 4: the 639 checks of synthesis, the sizes of the B-RASP circuits, the testing baseline | Reproduced, only in the full run | 9 |

Table 1 and Fig. 1 describe the tool and have no results. Absolute times depend on the machine; the shapes of the curves and the orders of
magnitude should match. A rerun gives the same verdicts, up to checks that end near a time limit and
the two results of Z3 named in step 3. The learners are seeded, but
Kind2 runs several engines at once and may return another counterexample in each run. A synthesis run can
then take other rounds, and a run that the paper reports as proved can end undecided, or the other way round.

## Installation and smoke test

```sh
sha256sum -c SHA256SUMS            # on macOS: shasum -a 256 -c SHA256SUMS
docker load -i raspv-image.tar.gz  # 1 to 2 minutes; prints "Loaded image: raspv:cav27"
docker run --rm --network none raspv:cav27 bash artifact/smoke.sh
```

The smoke test (@SMOKE_TIME@) asks every solver
in the image questions with known answers, for programs in every dialect. It learns small
programs and proves them correct, compiles two programs into transformers, checks three
reference programs against their datasets, and runs step 1. It prints one `ok` line per check
(41 in all) and ends with `smoke test passed`; `reference-output/smoke.txt` is our output.
`bash artifact/smoke.sh --unit-tests` runs the unit tests of the command line (about 7 minutes).

## Reproducing the results

Start a container that writes its results into a folder `out` on the host, and run the
commands of each step inside it, in `/raspv`:

```sh
mkdir -p out
docker run --rm -it --network none -v "$PWD/out:/out" raspv:cav27
```

Every long-running command prints one line per check or run as it goes. The script
`artifact/compare.py` compares a rerun with the recorded results that the paper reports,
restricted to what the rerun covers: it prints the paper's counts next to the rerun's, and
the number of contradictions (a check that one run proves and the other refutes), which
must be 0.

**Step 1: every number of the evaluation (1 minute).**

```sh
python3 benchmarks/paper_claims.py --verbose | tee /out/claims.txt
```

This runs no solver. Each line names a claim of the paper, the value recomputed from the
recorded results and the expected value. A claim also fails if the sentence of
`paper/main.tex` that states it is missing. The last line must be `344 of 344 claims hold`.
The script also regenerates Fig. 2 (`paper/routes-cactus.tex`) and the tables and macros that
the paper includes, and checks that they are the same files. `artifact/README.md` lists, for every part of
the paper, the recorded results behind it and the commands that produced them.

**Step 2: the session of Sect. 3 (Example 4, 1 minute).**

```sh
mkdir -p /tmp/session/dyck && cd /tmp/session
grep -v '^[+-],$' /raspv/benchmarks/learning/classic/dyck-1/train.csv | head -300 > dyck/train.csv
grep -v '^[+-],$' /raspv/benchmarks/learning/classic/dyck-1/test.csv > dyck/test.csv
cp /raspv/benchmarks/learning/reference/classic/dyck-1.crasp dyck-ref.crasp
/raspv/raspv crasp learn --data dyck/train.csv --alphabet a,b --out dyck.crasp --seed 1 | tail -1
/raspv/raspv crasp score dyck.crasp dyck/test.csv | grep accuracy
/raspv/raspv crasp verify equivalent dyck-ref.crasp dyck.crasp 2>&1 | tail -2; echo "exit code ${PIPESTATUS[0]}"
cat dyck.crasp; cd /raspv
```

The output matches the example: the program fits its 275 distinct words, scores 994 of 996 test
words, and is refuted by the counterexample `a a a a` (exit code 2). `dyck.crasp` is the
program of the example, before pruning to its live operators.

**Step 3: D-RASP (about 70 minutes).** Each command prints its progress. The comparison
after it must report 0 contradictions.

```sh
D=benchmarks/drasp; L=benchmarks/learning; C="python3 artifact/compare.py"; mkdir -p /out/drasp
# Table 4: translate the references of FLaRe and Classic and compare them on short and random words (1 minute)
python3 $D/drasp_check.py -j 2 --out /out/drasp/check.jsonl $L/reference
$C checks /out/drasp/check.jsonl $D/results/check-20261227.jsonl
# Table 5: the decompiled programs; diff shows only the solver's seconds (12 minutes,
# of which 10 on a check that stays open, as in the paper)
python3 $D/drasp_decompiled.py --out /out/drasp/decompiled.jsonl --table /out/drasp/table.tex
diff /out/drasp/table.tex paper/drasp-decompiled-table.tex
# Verification without translating back: 40 C-RASP sources (14 minutes) and 40 B-RASP sources (9 minutes)
python3 $D/drasp_direct.py -j 1 --limit 40 --out /out/drasp/direct.jsonl
$C checks /out/drasp/direct.jsonl $D/results/direct-20261228.jsonl
python3 $D/drasp_brasp.py -j 1 --limit 40 --out /out/drasp/brasp.jsonl
$C checks /out/drasp/brasp.jsonl $D/results/brasp-20270101/kind2.jsonl $D/results/brasp-20270101/kind2-second.jsonl
# The same kind of check with Eldarica and Spacer at once: 20 checks that Kind2 decides (3 minutes)
python3 $D/drasp_horn.py --set sample --route chc -j 1 --limit 20 --out /out/drasp/horn.jsonl
$C checks /out/drasp/horn.jsonl $D/results/chc-build2-20261229/sample-chc.jsonl
# Outputs on words of every length: 20 correct programs with Spacer (6 minutes; one proof took 176 s, the
# recorded limit was 120 s) and 40 programs with a planted error with Kind2 (1 minute)
python3 $D/sequences/run.py --routes z3 --timeout 600 /out/drasp/sequences.jsonl
python3 $D/sequences/run.py --routes kind2 --planted /out/drasp/sequences.jsonl
$C checks /out/drasp/sequences.jsonl $D/results/sequences-20270102/runs.jsonl
# Compilers: all 65 D-RASP programs (3 minutes), and 10 of the 61 programs with Tracr (2 minutes)
python3 $D/drasp_compile.py -j 2 --out /out/drasp/compile.jsonl
$C checks /out/drasp/compile.jsonl $D/results/compile-20261228.jsonl
python3 $L/tracr_check.py run --part 1/6 --out /out/drasp/tracr.jsonl
$C checks /out/drasp/tracr.jsonl $L/results/tracr-check-20261228.jsonl
# Table 3, D-RASP column: Classic, 5 seeds (9 minutes); the paper proves all 60 runs
python3 $L/run_synthesize.py --data $L/classic --drasp-references $D/references/classic --learners drasp \
  --seeds 1 2 3 4 5 --rounds 10 --timeout 1200 --verify-timeout 120 --drasp-search --drasp-learner growing \
  --drasp-more-words 40 --results /out/drasp/classic.jsonl
$C synthesis /out/drasp/classic.jsonl $D/results/synth-drasp-growing-cluster/runs/classic.*
# The 44 random languages, seed 1 (12 minutes)
N=benchmarks/random_languages
python3 $L/run_synthesize.py --data $N/data --drasp-references $N/references/drasp --learners drasp \
  --seeds 1 --rounds 10 --timeout 1200 --verify-timeout 120 --drasp-search --drasp-learner growing \
  --results /out/drasp/random.jsonl
$C synthesis /out/drasp/random.jsonl $D/results/synth-drasp-growing-20261231/new44/growing-40/runs/*
```

The table shows our own rerun in the image, on the paper's Intel laptop, while other programs ran on it.
On a slower or busy machine, a check near its 120 s limit can end undecided, so the rerun may decide
a few checks less than the paper.

| Sample | Checks | Decided (paper) | Decided (our rerun) | Contradictions |
| --- | ---: | ---: | ---: | ---: |
| Translations of the references | 30 | 30 | 30 | 0 |
| C-RASP sources, Kind2 | 40 | 37 | 36 | 0 |
| B-RASP sources, Kind2 | 40 | 38 | 38 | 0 |
| Eldarica and Spacer | 20 | 19 | 19 | 0 |
| Sequence programs, Spacer and Kind2 | 60 | 60 | 60 | 0 |
| `drasp compile`; Tracr | 65; 10 | 65; 10 | 65; 10 | 0 |
| Synthesis on Classic | 60 | 60 proved | 60 proved | 0 |
| Random languages, seed 1 | 44 | 37 proved, 7 refuted | 37 proved, 7 refuted | 0 |

Two recorded results of Z3 depend on its build, although both builds come from the same commit. The
paper reports that Spacer refutes all 40 programs with a planted error. This was on macOS. For one of them
(`most-frequent-huang` with a dropped weight), the Linux build in the image gives no answer within 600 s,
while the macOS build needs 32 s; Kind2 refutes it in seconds. Conversely, one of
the 369 proved runs of Table 3, `dyck1-depth-3` with seed 1, is proved only by the Linux build,
which the image contains; the macOS build gives no answer. The synthesis loop leaves this program
undecided, and Spacer then proves it (12 seconds):

```sh
RASPV_CHC_SEARCH=0 ./raspv drasp verify equivalent \
  $D/results/synth-drasp-growing-cluster/programs/dyck1-depth-3.drasp.s1.json \
  $D/references/expressivity/dyck1-depth-3.json --route chc --timeout 120      # PROVED
```

**Step 4: RASP, RASP-L, S-RASP and Transformer Programs (about 10 minutes).**

```sh
V=benchmarks/variants; L=benchmarks/learning; C="python3 artifact/compare.py"; mkdir -p /out/variants
# Outputs on words of every length, with Spacer: 30 comparisons and 46 planted errors (2 minutes)
python3 $V/sequences/run.py --routes z3 /out/variants/sequences.jsonl
python3 $V/sequences/run.py --routes z3 --planted /out/variants/sequences.jsonl
$C checks /out/variants/sequences.jsonl $V/results/sequences-20270102/runs.jsonl
# Table 7: Classic, 5 seeds (7 minutes); the paper proves 165 of these 180 runs
CLASSIC="a-before-b a-star-b-star aa-star anbn anbncn contains-ab count-eq dyck-1 tomita-1 tomita-2 tomita-4 tomita-7"
python3 $L/run_synthesize.py --data $L/classic --languages $CLASSIC --learners rasp rasp-l s-rasp \
  --seeds 1 2 3 4 5 --rounds 10 --timeout 1200 --verify-timeout 120 --variant-max-length 12 \
  --results /out/variants/classic.jsonl
$C synthesis /out/variants/classic.jsonl $V/results/learn-seeds1-5-20261230/runs/classic.*
# Learn a Transformer Program for a^n b^n, prove it, and run the Python file itself
./raspv rasp synthesize --dialect transformer-program --data $L/classic/anbn/train.csv --alphabet a,b \
  --reference $L/reference/classic/anbn.crasp --out /out/variants/anbn.py      # PROVED after 1 round(s)
python3 /out/variants/anbn.py aabb aab                                         # the label of each word
```

**Step 5: Fig. 2, the routes with ABC and Aalta (about 1.5 hours).**

```sh
bash artifact/route_inputs.sh unpack
(cd brasp && ENGINES="direct-abc elim-abc aalta" REPS=1 bash scripts/rerun_figure2.sh /out/routes)
python3 artifact/compare.py routes /out/routes
python3 paper/make-routes-cactus.py /out/routes /out/routes-cactus.tex
```

The first command extracts the 102 generated inputs and checks their checksums. The paper
reports 99 instances decided by `direct-abc` (the direct circuit with ABC), 97 by
`elim-abc` (ABC after eliminating the key position j) and 59 by `aalta`, each with the same verdict in
three passes; one pass may decide an instance more or less near the 900 s limit. The last
command redraws Fig. 2a,b with the rerun times of these routes and the recorded times of the
others (a comment in the file says which).

**Step 6: the B-RASP routes on the learned programs (about 30 minutes).**

```sh
python3 benchmarks/learning/crosscheck_brasp_routes.py --all-sets --out /out/brasp-routes
python3 artifact/compare.py crosscheck /out/brasp-routes
```

Four routes (the direct circuit and the eliminated formula, each with ABC and with NuSMV's
BDDs) check the 328 distinct pairs of a learned B-RASP program and its reference; the paper
reports that they all agree. The recorded verdicts are 257 proved and 71 refuted.

**Step 7: the C-RASP families for k ≤ 16 (about 1.5 hours).**

```sh
python3 benchmarks/literature/crasp_families.py --out /out/families --ks 1,2,4,8,16 --timeout 300
python3 artifact/compare.py families /out/families
```

The recorded results decide, of these 60 instances, 55 with Kind2 on Lustre, 60 with Kind2
on the Horn clauses, 57 with Eldarica, 58 with Spacer and 59 with their race (for all
132 instances: 92, 113, 98, 90 and 102, as in Table 2 of the paper). Set
`RASPV_CHC_LEMMAS=0` to rerun the Horn routes without the mined invariants (the right half
of Table 2).

**Step 8: synthesis on Classic (about 2 hours).**

```sh
L=benchmarks/learning; mkdir -p /out/synth
CLASSIC="a-before-b a-star-b-star aa-star anbn anbncn contains-ab count-eq dyck-1 tomita-1 tomita-2"
python3 $L/run_synthesize.py --data $L/classic --learners brasp --seeds 1 2 3 4 5 --rounds 10 \
  --timeout 1200 --verify-timeout 120 --results /out/synth/classic.brasp.jsonl
python3 $L/run_synthesize.py --data $L/classic --languages $CLASSIC --learners crasp --seeds 1 2 3 4 5 \
  --rounds 10 --timeout 1200 --verify-timeout 120 --results /out/synth/classic.crasp.jsonl
python3 artifact/compare.py synthesis /out/synth/classic.brasp.jsonl $L/results/synth-20261222/classic.brasp.*.jsonl
python3 artifact/compare.py synthesis /out/synth/classic.crasp.jsonl $L/results/synth-20261222/classic.crasp.*.jsonl
```

These are the counterexample-guided runs of Table 3 on Classic: 5 seeds per language,
up to 10 rounds, 20 minutes per run and 120 s per check. The recorded B-RASP runs prove
54 of 55; the recorded C-RASP runs on these 10 languages end with 38 proved, 5 refuted and
7 undecided. Table 3 adds the C-RASP runs for `tomita-4` and `tomita-7` and decides the
undecided final programs with the Horn-clause routes (53 of 60 proved). The recorded runs
come from a cluster with two cores per run; on a slower machine, a check near its 120 s
limit can end undecided instead. The C-RASP runs for `anbn` also vary from run to run on the same machine: with
seed 1, the recorded run ends proved after 4 rounds, and a rerun in the image ended undecided after 9.

**Step 9: everything (about a week of single-process time).** The table "Where each result
comes from" in `artifact/README.md` gives, for every part of the paper, the command that
produced the recorded results and its time on the paper's machine. Each results folder
also holds the exact commands of its run (`COMMANDS.sh`). They start with
`cd $HOME/work/cav27`, the authors' checkout, which the image links to `/raspv`, and call
the tool by its former name `./rasp`: use `./raspv` instead. A few of them also call macOS's
`caffeinate` or start in a second checkout, `~/work/cav27-bench`; drop the former and use
`/raspv` for the latter. The full route comparison of Fig. 2 in the image is

```sh
(cd brasp && ENGINES="direct-abc elim-abc direct-nusmv circuit-nusmv-kind aalta elim-nusmv-bdd elim-nusmv-bmc" \
  bash scripts/rerun_figure2.sh /out/routes-full)        # three passes, 1 to 2 days
```

and `python3 artifact/compare.py routes /out/routes-full` compares it with the paper.

**Optional parts.** Three repositories of other authors are not in this archive. Two of them (the first
and the last below) have no licence, so we may not copy from them. We used the last one as it was on
28 December 2026 and did not record its commit; the command below takes the last commit up to that day. With a network
connection, fetch the repositories on the host into `out`, and then run the commands in the container:

```sh
git clone https://github.com/princeton-nlp/TransformerPrograms out/tp && git -C out/tp checkout 59970de
git clone https://github.com/tech-srl/RASP out/rasp && git -C out/rasp checkout 61dde62
git clone https://github.com/lacoco-lab/decompiling_transformers out/huang
git -C out/huang checkout "$(git -C out/huang rev-list -1 --before='2026-12-28 23:59' HEAD)"
# in the container (the first takes up to 14 minutes per search, 4 threads):
mkdir -p /out/p /out/s /out/r
sh benchmarks/variants/results/published-20261229/COMMANDS.sh /out/tp /out/p            # Sect. 4
sh benchmarks/variants/results/published-sequence-20261230/COMMANDS.sh /out/tp /out/s   # Table 6
sh benchmarks/variants/results/original-rasp-20261229/COMMANDS.sh /out/rasp /out/r      # App. D
python3 benchmarks/drasp/decompiled_transformer.py --models /out/huang/share/saved_models
```

The first two also run the authors' own Python code to confirm the errors. That needs `pandas` and
`scikit-learn`, which the image does not contain; RASPV itself does not need them.

## Building the image and using RASPV beyond the paper

To build the image from source, use the commands below. This needs the network and takes about 45 minutes,
most of it for compiling Z3 and ABC. On 2 January 2027, the NuSMV website answered automated downloads with
a browser check. If the build stops there, download the file with a browser, as
`artifact/downloads/README.md` says.

```sh
tar -xzf raspv-source.tar.gz && cd raspv
docker build -f artifact/Dockerfile -t raspv:cav27 .
```

`README.md` of the repository describes the build without Docker (Java 21, sbt and the
solvers). The command line has four dialects, `brasp`, `crasp`, `drasp` and `rasp` (the last
reads RASP, RASP-L, S-RASP and Transformer Programs). `./raspv --help` and
`./raspv <dialect> <operation> --help` list the options. To use RASPV on a program of your own,
write the program and a reference into two files and ask whether they are equivalent:

```sh
printf 'ALPHABET: a b\nX = #a\nY = #b\nOut = X <= Y\n' > /tmp/mine.crasp             # at most as many a's as b's
REF=benchmarks/learning/reference/classic/count-eq.crasp                           # as many a's as b's
./raspv crasp eval /tmp/mine.crasp aabb
./raspv crasp verify equivalent /tmp/mine.crasp $REF                               # REFUTED, with a word
./raspv crasp verify subset $REF /tmp/mine.crasp                                   # PROVED
./raspv crasp translate /tmp/mine.crasp --to drasp --json --out /tmp/mine.json     # the same program in D-RASP
./raspv drasp verify empty /tmp/mine.json
./raspv crasp learn --data my-words.csv --alphabet a,b --out my.crasp              # lines +,word and -,word
./raspv crasp synthesize --help                                                    # learn and verify in a loop
```

`PROVED` holds for words of every length, unless you give `--max-length` or the program itself
has a length bound; then RASPV says so. `REFUTED` comes with a word on which the two programs differ.

The syntax of programs is described in `brasp/README.md`, `crasp/README.md`,
`benchmarks/drasp/README.md` and `benchmarks/variants/README.md`, with examples in
`brasp/examples/`, `crasp/examples/`, `benchmarks/literature/programs/`,
`benchmarks/drasp/references/` and `benchmarks/variants/`. Every route
answers PROVED (exit code 0), REFUTED (2) or UNKNOWN (3); an error exits with 1; the routes are listed in
`cli/src/main/scala/raspv/Cli.scala`, and a new backend needs an encoding of emptiness and a
parser for its answer (see `cli/src/main/scala/raspv/brasp/Drivers.scala` and
`cli/src/main/scala/raspv/crasp/`). The tests run with `bash artifact/smoke.sh --unit-tests` (the command line) and
`./raspv test all` (the B-RASP and C-RASP projects).

## License

RASPV is released under the MIT License (`LICENSE.txt`); the directory `crasp/` is under
the BSD 3-Clause License (`crasp/LICENSE`). Third-party components keep their licenses:
ABC (UC Berkeley permissive license), Kind2 (Apache 2.0), Aalta (GPL 3 or later),
Eldarica (BSD 3-Clause), Z3 (MIT), NuSMV 2.7.1 (LGPL 2.1 or later), Tracr (Apache 2.0) and its
Python packages, the FLaRe datasets (MIT, `benchmarks/learning/flare/LICENSE-FLaRe`), the
examples of Weiss et al. in the tests (MIT) and the programs of Huang et al. in
`benchmarks/drasp/` (CC BY 4.0). `artifact/README.md` lists where each comes from.
