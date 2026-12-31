# The growing D-RASP learner against the bottom-up learner

`drasp synthesize --search` on a Mac, two runs at a time, 300 training words, 120 s per check, 20 minutes per run, 10 rounds
unless stated. `growing` is the default learner; its default adds 40 further wrong words per round (`--more-words`).

- `known75/`: the 75 languages, seeds 1-5. The bottom-up runs to compare with are `../synth-drasp-bottom-up-cluster-20261231`
  (another machine). The learner was developed on these languages, so this is not a test on unseen ones.
- `new44/`: `../../../random_languages`, seeds 1-5, both learners with 0 and with 40 further words. Used once, after the
  learner was final; no change to it since. The classes were chosen with the gaps of the bottom-up learner known: see the
  README there. The five runs of a language are not independent.
- `new44/template/`: the two-layer learner (`--learner template`) on the same 44 languages, seed 1 only.
- `known75-bottom-up-40/`, `known75-growing-0/`: the same split on the 75 languages, seed 1.
- `rounds30/`: 30 rounds for the languages that `growing` did not prove with every seed. A separate setting: do not add it
  to the counts for 10 rounds.
- `after/`: last programs of runs on the 75 languages that the loop left undecided; `chc` (Eldarica and Z3) counts.
- `summary.txt`: `summary.py`. `held-out.txt`: `held_out.py`, every proved program on the recorded words that were neither
  among its training words nor added by the loop. `run.py` makes the runs.
