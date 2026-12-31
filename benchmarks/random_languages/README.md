# 44 random languages

Languages to test a learner on that it was not developed on. `draw.py` draws them with a fixed seed: four in each of
eleven classes (its docstring lists the classes, the ranges and the rules for dropping a draw), over 2 to 4 letters.

    python3 benchmarks/random_languages/draw.py          # the samples, the C-RASP references and data/manifest.json
    python3 benchmarks/random_languages/check.py -j 2    # checks the references and translates them to D-RASP
    shasum -a 256 -c benchmarks/random_languages/SHA256SUMS

The sample files are not in the repository; the draw is deterministic and `data/manifest.json` has their checksums.
`draw.py` reads the recorded words of the 75 languages of the synthesis benchmark, so run
`benchmarks/literature/generate.py` first.

- 54 draws, 44 kept. Dropped: 4 that equal one of the 75 languages or an earlier draw up to a renaming of letters, 3
  nearly trivial ones, and 3 with too few words on one side. `data/manifest.json` lists them.
- Each C-RASP reference labels all recorded words as the membership function does, and a second, separately written
  membership test agrees with it. Kind2 proved the 44 D-RASP references equivalent to their C-RASP sources
  (`references/manifest.json`).
- SHA-256 of the set (see `check.py`): `0dac5d5a7af93538739e9779b363d6f6deee15537abe367c5480f5ffc26b7589`.

**How independent the set is.** It was fixed on 31 December 2026 before `--learner growing` was written, no learner had
run on it, and it was used once, after that learner was final. The members come from the script, but the classes and their
ranges were chosen by hand after a study of the 14 languages that `--learner bottom-up` never solved, so with knowledge
of what that learner lacks: residues of the length other than parity and bounded nesting are two of the eleven classes.
Any later learner that is developed with these results in view needs another set.
