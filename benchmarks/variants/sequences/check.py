#!/usr/bin/env python3
"""Runs every program of this folder with `raspv rasp eval --outputs sequence` on all words of up to --length letters, and
compares the outputs at all positions with a definition of its task in Python. The Transformer Programs are Python, and
are also run directly. Exits with 1 on a difference.
"""

import argparse
import concurrent.futures
import contextlib
import importlib.util
import itertools
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
RASPV = HERE.parents[2] / "raspv"


def dyck(w):
    depths = [0]
    for x in w:
        depths.append(depths[-1] + (1 if x == "a" else -1))
    return 0 if min(depths) < 0 else 1 if depths[-1] == 0 else 2


# The output after a word, from the word alone.
TASKS = {
    "balance": ("ab", lambda w: w.count("a") - w.count("b")),
    "dyck-labels": ("ab", dyck),
    "majority": ("ab", lambda w: 0 if 2 * w.count("a") == len(w) else 1 if 2 * w.count("a") > len(w) else 2),
    "new-letter": ("abc", lambda w: int(w[-1] not in w[:-1])),
    "occurrences": ("ab", lambda w: w.count(w[-1])),
    "position-mod-3": ("ab", lambda w: len(w) % 3),
    "previous-letter": ("ab", lambda w: 0 if len(w) == 1 else "ab".index(w[-2]) + 1),
}


def programs():
    return sorted(f for f in HERE.iterdir() if f.name.split(".")[0] in TASKS and f.suffix != ".csv")


def words(letters, length):
    return ["".join(w) for n in range(1, length + 1) for w in itertools.product(letters, repeat=n)]


def differences(file, length):
    letters, output = TASKS[file.name.split(".")[0]]
    ws = words(letters, length if len(letters) == 2 else length * 5 // 8)
    expected = [" ".join(str(output(w[:i])) for i in range(1, len(w) + 1)) for w in ws]
    done = subprocess.run([RASPV, "rasp", "eval", file, "-", "--outputs", "sequence"], input="\n".join(ws) + "\n",
                          capture_output=True, text=True, check=True)
    found = [("raspv", done.stdout.splitlines())]
    if file.name.endswith(".transformer.py"):
        spec = importlib.util.spec_from_file_location("program", file)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        with contextlib.chdir(HERE):  # for its weights; <s> is the first token
            found.append(("python", [" ".join(module.run(["<s>", *w])[1:]) for w in ws]))
    wrong = [f"{file.name} ({how}) on {w}: {g}, expected {e}" for how, got in found if len(got) == len(ws)
             for w, g, e in zip(ws, got, expected) if g != e]
    wrong += [f"{file.name} ({how}): {len(got)} lines for {len(ws)} words" for how, got in found if len(got) != len(ws)]
    return file.name, len(ws), wrong


def main():
    args = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    args.add_argument("--length", type=int, default=10)
    a = args.parse_args()
    files = programs()
    # The Transformer Programs read their weights from the current folder, so those run one after the other.
    direct = [f for f in files if f.name.endswith(".transformer.py")]
    results = [differences(f, a.length) for f in direct]
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        results += pool.map(lambda f: differences(f, a.length), [f for f in files if f not in direct])
    for name, n, wrong in sorted(results):
        print(f"{name}: {n} words, {len(wrong)} differences")
        for line in wrong[:3]:
            print("  " + line)
    sys.exit(any(wrong for _, _, wrong in results))


if __name__ == "__main__":
    main()
