# CAV 2027 Artifact: RASPV: A Multi-Backend Verifier and Synthesizer for Transformer Programs

Hongjian Jiang, Matthew Hague, Philipp Rümmer, Pascal Bergsträßer, Ryan Cotterell and
Anthony W. Lin. Artifact of the CAV 2027 paper of the same title (an application paper).

RASPV learns B-RASP and C-RASP programs from labelled words and verifies them against a
reference program on words of every length, by reducing emptiness, inclusion and
equivalence to the emptiness of one program and sending it to a backend: ABC, NuSMV or an
LTLf solver for B-RASP, Kind2, Eldarica or Z3 for C-RASP. The artifact contains RASPV
with these solvers in a Docker image, all benchmarks with their reference programs, the
recorded results of every experiment in the paper with the commands that produced them,
and scripts that recompute every number, table and figure of the evaluation from those
results.

- Source repository: https://github.com/hongjianjiang/RASPV (commit @COMMIT@)
- DOI of this version: @DOI@

## Contents

| File | Contents |
| --- | --- |
| `README.md` | this file |
| `LICENSE.txt` | the MIT License of RASPV (third-party licenses below) |
| `raspv-image.tar.gz` | the Docker image `raspv:cav27` (`linux/amd64`, @IMAGE_SIZE@ loaded): RASPV, its solvers, the benchmarks and the recorded results in `/raspv` |
| `raspv-source.tar.gz` | the same files as source: the repository with its submodules (ABC, Kind2, Aalta) and the datasets that git does not track; build the image from it, or use RASPV without Docker |
| `reference-output/` | the output of the smoke test and of steps 1 and 2 below on our machine |
| `SHA256SUMS` | checksums of the files above |

## Requirements

- RAM: 8 GB for Docker (the B-RASP solvers are limited to 6 GB each, as in the paper);
  the smoke test and steps 1 and 2 need less than 4 GB.
- CPU cores: 2 or more (every command below runs one check at a time, but Kind2 runs its
  engines in parallel); the paper's machine had 4 (Intel Core i7-1068NG7, 16 GB), and the
  synthesis runs had 2 each on a cluster of AMD EPYC 7662 nodes.
- Internet: no. The image works with `--network none`; only building the image from
  source downloads packages.
- Disk: 8 GB: this archive (1.2 GB), its unpacked files (1.2 GB), the loaded image
  (2.8 GB) and the results.
- Architecture: `x86_64`. We have not built an `arm64` image; on Apple silicon, Docker
  Desktop can run the `amd64` image under emulation, which we have not tested and which
  makes every time longer.
- Time: smoke test @SMOKE_TIME@; steps 1 and 2 about 2 minutes; steps 3 to 6 (a
  representative subset) about 6 hours; step 7 (everything) about a week of single-process
  time.

## What this artifact reproduces

| Paper element | Status | Step |
| --- | --- | --- |
| Every number of Sect. 4, Tables 1 and 2 and Fig. 2, and those that the abstract, introduction and conclusions repeat, recomputed from the recorded results | Reproduced | 1 |
| Example 3: the session that learns, scores and refutes a C-RASP program for Dyck-1 | Reproduced | 2 |
| Fig. 2a,b: the routes with ABC on both circuits (99 and 97 of 102 instances decided) and with Aalta | Reproduced (one pass instead of three) | 3 |
| Fig. 2a: the four routes with NuSMV | Reproduced, only in the full run | 7 |
| Fig. 2b: the routes with BLACK, Lisa and Lydia | Not reproduced in the image, which does not contain these solvers (their build needs Spot, MONA, CUDD and a C++20 LLVM toolchain); `brasp/scripts/ltlf_solvers/install.sh` builds them on macOS, and step 1 checks the paper against their recorded results | – |
| Sect. 4: the B-RASP routes agree on the 328 pairs of a learned program and its reference (257 proved, 71 refuted) | Reproduced | 4 |
| Table 1: the C-RASP families (decided instances per route) | Reproduced for k ≤ 16 (60 of the 132 instances); all k in the full run | 5, 7 |
| Table 2 and Fig. 2c: synthesis | Reproduced on Classic (105 of the 680 runs); all sets in the full run | 6, 7 |
| Sect. 4: the C-RASP routes on the 639 checks of synthesis, the sizes of the B-RASP circuits, the testing baseline | Reproduced, only in the full run | 7 |

Absolute times depend on the machine; the shapes of the curves and the orders of
magnitude should match. A rerun gives
the same verdicts, up to checks that end near a time limit; the learners are seeded, so
their results depend on the machine only through time limits.

## Installation and smoke test

```sh
sha256sum -c SHA256SUMS            # on macOS: shasum -a 256 -c SHA256SUMS
docker load -i raspv-image.tar.gz  # 1 to 2 minutes; prints "Loaded image: raspv:cav27"
docker run --rm --network none raspv:cav27 bash artifact/smoke.sh
```

The smoke test (@SMOKE_TIME@) runs the unit tests of the command line, asks every solver
in the image questions with known answers, learns a small program and proves it correct, checks three reference programs against their datasets,
and runs step 1. It prints one `ok` line per check (25 in all) and ends with
`smoke test passed`; `reference-output/smoke.txt` is our output.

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

Each line names a claim of the paper, the value recomputed from the recorded results and
the expected value; a claim also fails if the sentence of `paper/main-10p.tex` that states
it is missing. The last line must be `173 of 173 claims hold`. The script also regenerates
Fig. 2 (`paper/routes-cactus.tex`) and the macros of `paper/learning-numbers.tex` and checks
that they equal the files the paper includes. `artifact/README.md` lists, for every part of
the paper, the recorded results behind it and the commands that produced them.

**Step 2: the session of Example 3 (1 minute).**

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

The output matches Example 3: the program fits its 275 distinct words, scores 994 of 996 test
words, and is refuted by the counterexample `a a a a` (exit code 2). `dyck.crasp` is the
program of Example 3, before pruning to its live operators.

**Step 3: Fig. 2, the routes with ABC and Aalta (about 1.5 hours).**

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

**Step 4: the B-RASP routes on the learned programs (about 30 minutes).**

```sh
python3 benchmarks/learning/crosscheck_brasp_routes.py --all-sets --out /out/brasp-routes
python3 artifact/compare.py crosscheck /out/brasp-routes
```

Four routes (the direct circuit and the eliminated formula, each with ABC and with NuSMV's
BDDs) check the 328 distinct pairs of a learned B-RASP program and its reference; the paper
reports that they all agree, with 257 proved and 71 refuted.

**Step 5: the C-RASP families for k ≤ 16 (about 1.5 hours).**

```sh
python3 benchmarks/literature/crasp_families.py --out /out/families --ks 1,2,4,8,16 --timeout 300
python3 artifact/compare.py families /out/families
```

The recorded results decide, of these 60 instances, 55 with Kind2 on Lustre, 60 with Kind2
on the Horn clauses, 57 with Eldarica, 58 with Spacer and 59 with their race (for all
132 instances: 92, 113, 98, 90 and 102, as in Table 1 of the paper). Set
`RASPV_CHC_LEMMAS=0` to rerun the Horn routes without the mined invariants (the right half
of Table 1).

**Step 6: synthesis on Classic (about 2 hours).**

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

These are the counterexample-guided runs of Table 2 on Classic: 5 seeds per language,
up to 10 rounds, 20 minutes per run and 120 s per check. The recorded B-RASP runs prove
54 of 55; the recorded C-RASP runs on these 10 languages end with 38 proved, 5 refuted and
7 undecided. Table 2 adds the C-RASP runs for `tomita-4` and `tomita-7` and decides the
undecided final programs with the Horn-clause routes (53 of 60 proved). The recorded runs
come from a cluster with two cores per run; on a slower machine, a check near its 120 s
limit can end undecided instead.

**Step 7: everything (about a week of single-process time).** The table "Where each result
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

## Building the image and using RASPV beyond the paper

To build the image from source (this needs the network; about 35 minutes, most of it
compiling Z3 and ABC):

```sh
tar -xzf raspv-source.tar.gz && cd raspv
docker build -f artifact/Dockerfile -t raspv:cav27 .
```

`README.md` of the repository describes the build without Docker (Java 21, sbt and the
solvers). The command line `./raspv` learns, scores, translates, verifies and synthesizes
programs in both dialects; `./raspv --help` and `./raspv <dialect> <operation> --help` list
the options. For example:

```sh
./raspv brasp verify empty brasp/examples/brasp/contains_ab.brasp                  # REFUTED
./raspv crasp verify subset benchmarks/literature/programs/crasp/anbn.crasp \
  benchmarks/literature/programs/crasp/dyck-1.crasp --route eldarica              # PROVED
./raspv crasp learn --data my-words.csv --alphabet a,b --out my.crasp             # +,word / -,word lines
./raspv crasp synthesize --help
```

The syntax of programs is described in `brasp/README.md` and `crasp/README.md`, with
examples in `brasp/examples/`, `crasp/examples/` and `benchmarks/*/programs/`. Every route
answers PROVED (exit code 0), REFUTED (2) or UNKNOWN (3); the routes are listed in
`cli/src/main/scala/raspv/Cli.scala`, and a new backend needs an encoding of emptiness and a
parser for its answer (see `cli/src/main/scala/raspv/brasp/Drivers.scala` and
`cli/src/main/scala/raspv/crasp/`). The tests run with `(cd cli && sbt test)`,
`./raspv test all` and `python3 -m unittest discover -s tests`.

## License

RASPV is released under the MIT License (`LICENSE.txt`); the directory `crasp/` is under
the BSD 3-Clause License (`crasp/LICENSE`). Third-party components keep their licenses:
ABC (UC Berkeley permissive license), Kind2 (Apache 2.0), Aalta (GPL 3 or later),
Eldarica (BSD 3-Clause), Z3 (MIT), NuSMV 2.7.1 (see nusmv.fbk.eu), and the FLaRe datasets
in `benchmarks/learning/flare/` (MIT, `benchmarks/learning/flare/LICENSE-FLaRe`).
`artifact/README.md` lists where each comes from.
