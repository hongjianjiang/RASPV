#!/usr/bin/env python3
"""Runs `raspv rasp verify equivalent --outputs sequence` on the programs of this folder for words of every length, one solver
at a time, and writes one JSON line per run.

Every pair is tried with Kind2, then Eldarica, then Z3, each alone and without trying short words first, so that the verdict is
the solver's. With --planted the first program has an error (ERRORS). The solvers are found as `raspv` finds them.
"""

import argparse
import json
import os
import shutil
import subprocess
import tempfile
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
RASPV = HERE.parents[2] / "raspv"
DIALECTS = ("py", "rasp", "srasp", "transformer.py")
TASKS = ("balance", "dyck-labels", "majority", "new-letter", "occurrences", "position-mod-3", "previous-letter")
# Every program with its C-RASP reference, and a few with each other.
PAIRS = [(f"{t}.{d}", f"{t}.crasp") for t in TASKS for d in DIALECTS if (HERE / f"{t}.{d}").exists()] + [
    ("balance.rasp", "balance.py"), ("dyck-labels.rasp", "dyck-labels.srasp"), ("majority.transformer.py", "majority.rasp"),
    ("new-letter.transformer.py", "new-letter.srasp"), ("occurrences.rasp", "occurrences.srasp"),
    ("position-mod-3.srasp", "position-mod-3.py"), ("previous-letter.transformer.py", "previous-letter.rasp")]
# One text of each program, and what stands there instead.
ERRORS = {
    "balance.py": [("x == 1)", "x != 0) + 1"), ("cumsum(x == 0)", "cumsum(x == x)")],
    "balance.rasp": [("else -1", "else 0"), ('tokens == "a"', 'tokens == "b"')],
    "dyck-labels.py": [("c > o", "c >= o"), ("opens == closes, full(x, 1)", "opens == closes, full(x, 2)")],
    "dyck-labels.rasp": [("depth < 0", "depth < -1"), ("(1 if depth == 0", "(1 if depth == 1")],
    "dyck-labels.srasp": [("below | was_below", "below"), ("opens = closes", "opens <= closes + 1")],
    "majority.py": [("a > b", "a >= b - 1"), ("a == b", "a + 1 == b")],
    "majority.rasp": [("share == 0.5", "share == 0.25"), ("share > 0.5", "share > 0.75")],
    "majority.srasp": [("bs < as", "bs < as + 2"), ("as = bs", "as = bs + 3")],
    "majority.transformer.py": [("count_a,_,0,1,-1", "count_a,_,0,2,-1"), ("count_b,_,0,-1,1", "count_b,_,0,-1,2")],
    "new-letter.py": [("== 1", "<= 2"), ("== 1", "== 3")],
    "new-letter.rasp": [("indices, <)", "indices, <=)"), ("tokens, tokens, ==", "tokens, tokens, !=")],
    "new-letter.srasp": [(" | is_c@j & is_c@i", ""), ("& !seen", "& seen")],
    "new-letter.transformer.py": [("ones,_,0,1.5", "ones,_,0,2.5"), ("count,_,1,0", "count,_,1,0.5")],
    "occurrences.py": [("num_prev(x, x)", "num_prev(x, x) + 1"), ("num_prev(x, x)", "num_prev(x, full(x, 0))")],
    "occurrences.rasp": [("indices, <=", "indices, <"), ("tokens, tokens, ==", "tokens, tokens, !=")],
    "occurrences.srasp": [("is_a ?", "is_b ?"), ("psum(is_b)", "psum(is_a)")],
    "position-mod-3.py": [("(x) % 3", "(x) % 4"), ("+ 1", "+ 2")],
    "position-mod-3.rasp": [("% 3", "% 6"), ("+ 1", "+ 2")],
    "position-mod-3.srasp": [("% 3", "% 2"), ("pos % 3", "pos % 3 + 1")],
    "previous-letter.py": [("(x, 1)", "(x, 2)"), ("(x, 1)", "(x, 1, default=1)")],
    "previous-letter.rasp": [("indices - 1", "indices - 2"), ("else 2", "else 3")],
    "previous-letter.srasp": [("? 1 :", "? 2 :"), ("is_b@j", "is_a@j")],
    "previous-letter.transformer.py": [("previous,b,0,0,1", "previous,b,0,1,0"), ("previous,<s>,1,0,0", "previous,<s>,0,1,0")],
}


def with_error(program, number, folder):
    """A copy of the program with the error; for a Transformer Program the error is in its weights."""
    old, new = ERRORS[program][number]
    weights = HERE / program.replace(".py", "_weights.csv")
    changed = weights if weights.exists() else HERE / program
    text = changed.read_text()
    assert text.count(old) == 1, (program, old)
    shutil.copy(HERE / program, folder)
    Path(folder, changed.name).write_text(text.replace(old, new))
    return Path(folder, program)


def main():
    args = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    args.add_argument("out", type=Path, help="append the records to this file; runs that it holds are skipped")
    args.add_argument("--routes", default="kind2,eldarica,z3")
    args.add_argument("--timeout", type=int, default=120)
    args.add_argument("--planted", action="store_true")
    a = args.parse_args()
    done = set()
    if a.out.exists():
        for line in a.out.read_text().splitlines():
            r = json.loads(line)
            done.add((r["program"], r["reference"], r["planted"], r["route"]))
    jobs = [(p, r, None) for p, r in PAIRS]
    if a.planted:
        jobs = [(p, r, k) for p, r in PAIRS if r.endswith(".crasp") for k in range(len(ERRORS[p]))]
    for program, reference, error in jobs:
        planted = None if error is None else " -> ".join(ERRORS[program][error])
        for route in a.routes.split(","):
            if (program, reference, planted, route) in done:
                continue
            with tempfile.TemporaryDirectory() as folder:
                file = HERE / program if error is None else with_error(program, error, folder)
                start = time.monotonic()
                run = subprocess.run(
                    [RASPV, "rasp", "verify", "equivalent", file, HERE / reference, "--outputs", "sequence", "--max-words", "0",
                     "--route", route, "--timeout", str(a.timeout)],
                    capture_output=True, text=True, env={**os.environ, "RASPV_CHC_SEARCH": "0"})
            lines = run.stderr.splitlines()
            find = lambda p: next((x.removeprefix(p).strip() for x in lines if x.startswith(p)), None)
            word = [x for x in lines if x.startswith("counterexample:")]
            record = {
                "program": program, "reference": reference, "planted": planted, "route": route,
                "verdict": (run.stdout.split() or ["UNKNOWN" if run.returncode == 3 else "ERROR"])[0].rstrip(":"),
                "code": run.returncode, "seconds": round(time.monotonic() - start, 2),
                "counterexample": word[0].removeprefix("counterexample:").split(" (")[0].strip() if word else None,
                "outputs": [find("  first program:"), find("  second program:")] if word else None,
                "simplified": "property: simplified to true by the translation" in lines}
            if record["verdict"] in ("ERROR", "UNSUPPORTED"):
                record["message"] = (run.stdout + run.stderr)[-500:]
            with a.out.open("a") as f:
                f.write(json.dumps(record) + "\n")
            print(json.dumps(record), flush=True)


if __name__ == "__main__":
    main()
