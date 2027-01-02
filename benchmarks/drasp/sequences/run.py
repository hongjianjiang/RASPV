#!/usr/bin/env python3
"""Runs `raspv drasp verify` on the programs of this folder, one solver at a time, and writes one JSON line per run.

Every pair is tried with Kind2, then Eldarica, then Z3, each alone and without the search for short counterexamples, so
that the verdict is the solver's. With --planted, the programs have an error: two output symbols are exchanged (swap) or
one of them gets no weight (drop). The solvers are found as `raspv drasp verify` finds them.
"""

import argparse
import json
import os
import subprocess
import tempfile
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
RASPV = HERE.parents[2] / "raspv"
PAIRS = [
    ("generates", "majority-huang.json", "majority.crasp"),
    ("generates", "most-frequent-huang.json", "most-frequent.crasp"),
    ("outputs", "most-frequent-so-far.json", "most-frequent-so-far.crasp"),
    ("outputs", "most-frequent-so-far-2.json", "most-frequent-so-far.crasp"),
    ("outputs", "most-frequent-so-far-2.json", "most-frequent-so-far.json"),
    ("outputs", "dyck-labels.json", "dyck-labels.crasp"),
    ("outputs", "dyck-labels-2.json", "dyck-labels.crasp"),
    ("outputs", "dyck-labels-2.json", "dyck-labels.json"),
    ("outputs", "position-parity.json", "position-parity.crasp"),
    ("outputs", "position-parity-2.json", "position-parity.crasp"),
    ("outputs", "position-parity-2.json", "position-parity.json"),
    ("outputs", "last-of-kind.json", "last-of-kind.brasp"),
    ("outputs", "last-of-kind-2.json", "last-of-kind.brasp"),
    ("outputs", "last-of-kind-2.json", "last-of-kind.json"),
    ("generates", "sort-2.json", "sort-2.crasp"),
    ("generates", "sort-3.json", "sort-3.crasp"),
    ("generates", "sort-4.json", "sort-4.crasp"),
    ("generates", "count-5.json", "count-5.crasp"),
    ("generates", "count-8.json", "count-8.crasp"),
    ("generates", "unique-reverse-4.json", "unique-reverse-4.crasp"),
]


def planted(program, kind):
    p = json.loads(program.read_text())
    s = p["symbols"]
    if kind == "swap":
        s["outputs"][:2] = s["outputs"][1::-1]
    else:
        s["bias"][0] = "0"
        for term in s["terms"]:
            for row in term["matrix"]:
                row[0] = "0"
    return json.dumps(p)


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
    for relation, program, reference in PAIRS:
        for kind in ("swap", "drop") if a.planted else (None,):
            for route in a.routes.split(","):
                if (program, reference, kind, route) in done:
                    continue
                with tempfile.TemporaryDirectory() as folder:
                    file = HERE / program
                    if kind:
                        file = Path(folder, program)
                        file.write_text(planted(HERE / program, kind))
                    start = time.monotonic()
                    done_run = subprocess.run(
                        [RASPV, "drasp", "verify", relation, file, HERE / reference, "--route", route, "--timeout", str(a.timeout)],
                        capture_output=True, text=True, env={**os.environ, "RASPV_CHC_SEARCH": "0"})
                lines = done_run.stderr.splitlines()
                find = lambda p: next((x.removeprefix(p).strip() for x in lines if x.startswith(p)), None)
                record = {
                    "relation": relation, "program": program, "reference": reference, "planted": kind, "route": route,
                    "verdict": (done_run.stdout.split() or ["UNKNOWN" if done_run.returncode == 3 else "ERROR"])[-1], "code": done_run.returncode,
                    "seconds": round(time.monotonic() - start, 2), "counterexample": find("counterexample:"),
                    "confirmed": find("after it,"), "simplified": "property: simplified to true by the translation" in lines}
                with a.out.open("a") as f:
                    f.write(json.dumps(record) + "\n")
                print(json.dumps(record), flush=True)


if __name__ == "__main__":
    main()
