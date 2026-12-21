# C-RASP families, 2026-12-18 (300 s per check)

Decided instances of 11 (k = 1, 2, 4, ..., 1024) and the largest k decided. A refutation counts only
with a counterexample within the limit (the z3 route asks Eldarica for the derivation of words longer
than 8, so some z3 refutations end without one after the limit). Within a (family, route) series,
larger k are skipped after the first undecided instance. All verdicts agree with the definitions and
every counterexample was checked against them. Shared machine: times are indicative.

| Family | kind2 | kind2-ts | eldarica | z3 | race |
|---|---|---|---|---|---|
| dyck-chain | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) |
| dyck-refute | 5 (k ≤ 16) | 5 (k ≤ 16) | 6 (k ≤ 32) | 6 (k ≤ 32) | 6 (k ≤ 32) |
| thr-chain | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) |
| thr-refute | 7 (k ≤ 64) | 7 (k ≤ 64) | 8 (k ≤ 128) | 7 (k ≤ 64) | 8 (k ≤ 128) |
| mod-chain | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) |
| mod-refute | 8 (k ≤ 128) | 8 (k ≤ 128) | 8 (k ≤ 128) | 4 (k ≤ 8) | 8 (k ≤ 128) |
| run-chain | 6 (k ≤ 32) | 8 (k ≤ 128) | 3 (k ≤ 4) | 7 (k ≤ 64) | 7 (k ≤ 64) |
| run-refute | 7 (k ≤ 64) | 7 (k ≤ 64) | 3 (k ≤ 4) | 4 (k ≤ 8) | 4 (k ≤ 8) |
| slack-chain | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) |
| slack-refute | 5 (k ≤ 16) | 6 (k ≤ 32) | 6 (k ≤ 32) | 6 (k ≤ 32) | 6 (k ≤ 32) |
| ratio-chain | 0 | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) | 11 (k ≤ 1024) |
| ratio-refute | 6 (k ≤ 32) | 9 (k ≤ 256) | 7 (k ≤ 64) | 5 (k ≤ 16) | 7 (k ≤ 64) |
| total | 88/132 | 105/132 | 96/132 | 94/132 | 101/132 |
| median s | 4.8 | 4.9 | 15.0 | 4.0 | 4.3 |

Decided by at least one route: 107/132
