#!/usr/bin/env python3
"""Checks the references in this folder against a definition of each task in Python, on every short word.

Nothing is shared with RASPV: the C-RASP rules are evaluated here, and the B-RASP rules by brasp.synthesis.EvaluateWords
of the brasp project (--brasp CLASSPATH; skipped without it). A definition says for a word whether an output is asked
after it and, if so, which one (None for no output). For the tasks marked "generates", the letters after the first asked
position must be the outputs themselves. Exits with 1 on a difference.
"""

import argparse
import itertools
import re
import subprocess
import sys
import tempfile
from collections import Counter
from pathlib import Path

HERE = Path(__file__).resolve().parent
NOT_ASKED = "not asked"


# -- the tasks ----------------------------------------------------------------------------------------------------

def most_common(letters):
    counts = Counter(letters).most_common(2)
    return counts[0][0] if counts and (len(counts) == 1 or counts[0][1] > counts[1][1]) else None


def split(word):
    """The input before the first sep and what was written after it, or None without a sep."""
    if "sep" not in word:
        return None
    k = word.index("sep")
    return word[:k], word[k + 1:]


def majority(word):
    parts = split(word)
    if parts is None or parts[1] or most_common(parts[0]) is None:
        return NOT_ASKED
    return most_common(parts[0])


def written(target):
    """The task s sep target(s) eos; target gives None for an input that is not in the task."""
    def task(word):
        parts = split(word)
        if parts is None or "sep" in parts[1]:
            return NOT_ASKED
        goal = target(parts[0])
        if goal is None or parts[1] != goal[:len(parts[1])]:
            return NOT_ASKED
        return (goal + ["eos"])[len(parts[1])]
    return task


def counting(s):
    if len(s) != 2 or not int(s[0][1:]) < int(s[1][1:]):
        return None
    return [f"n{i}" for i in range(int(s[0][1:]), int(s[1][1:]) + 1)]


def dyck(word):
    height = 0
    for a in word:
        height += 1 if a == "l" else -1
        if height < 0:
            return "F"
    return "T" if height == 0 else "P"


def last_of_kind(word):
    kept = [a for a in word if a != "c"]
    return kept[-1] if kept else None


def parity(word):
    return "odd" if len(word) % 2 else "even"


TASKS = [
    ("majority.crasp", majority, True, 9),
    ("most-frequent.crasp", majority, True, 3),
    ("most-frequent-so-far.crasp", most_common, False, 8),
    ("dyck-labels.crasp", dyck, False, 12),
    ("position-parity.crasp", parity, False, 8),
    ("sort-2.crasp", written(sorted), True, 10),
    ("sort-3.crasp", written(sorted), True, 8),
    ("sort-4.crasp", written(sorted), True, 7),
    ("count-5.crasp", written(counting), True, 6),
    ("count-8.crasp", written(counting), True, 5),
    ("unique-reverse-4.crasp", written(lambda s: s[::-1] if len(set(s)) == len(s) else None), True, 7),
    ("last-of-kind.brasp", last_of_kind, False, 7),
    ("last-of-kind-2.brasp", last_of_kind, False, 7),
]


# -- C-RASP rules -----------------------------------------------------------------------------------------------------

class Rules:
    """The part of C-RASP that the references here use: one rule per line, counts #x and #<(1) x, and %2."""

    def __init__(self, text):
        lines = [re.sub(r"//.*", "", line).strip() for line in text.splitlines()]
        lines = [line for line in lines if line]
        self.alphabet = lines[0].removeprefix("ALPHABET:").split()
        self.bodies, self.counts = {}, {}
        for line in lines[1:]:
            name, body = (x.strip() for x in line.split("=", 1))
            if re.fullmatch(r"#\w+", body):
                self.counts[name] = body[1:]
            else:
                self.bodies[name] = compile(self.python(body), name, "eval")

    def python(self, body):
        body = re.sub(r"#<\(1\)\s*(\w+)", r"BACK(@\1@)", body)
        body = re.sub(r"%(\d+)\s*=", r"POS % \1 =", body)
        body = re.sub(r"(?<![<])=", "==", body)
        body = body.replace("!", " not ").replace("&", " and ").replace("|", " or ")
        body = re.sub(r"(?<![@\w])(?!(?:not|and|or|BACK|POS)\b)([A-Za-z_]\w*)", r'V("\1")', body)
        return body.replace("@", '"').strip()

    def start(self):
        return 0, {}, Counter()

    def read(self, state, letter):
        """The state after the letter, and the values of the rules there."""
        position, before, sums = state
        values, totals = {}, Counter(sums)

        def value(name):
            if name in self.alphabet:
                return name == letter
            if name in self.counts:
                key = ("count", name)
                if key not in values:
                    values[key] = sums[name] + bool(value(self.counts[name]))
                return values[key]
            if name not in values:
                values[name] = bool(eval(self.bodies[name], {"V": value, "POS": position, "BACK": lambda x: int(before.get(x, False))}))
            return values[name]

        now = {name: value(name) for name in self.bodies}
        for name in self.counts:
            totals[name] = value(name)
        return (position + 1, now, totals), now


def crasp_tables(path, longest):
    rules = Rules(path.read_text())
    table = {}
    level = {(): rules.start()}
    for _ in range(longest):
        after = {}
        for word, state in level.items():
            for a in rules.alphabet:
                after[word + (a,)], table[word + (a,)] = rules.read(state, a)
        level = after
    return rules.alphabet, table


def brasp_tables(path, longest, classpath):
    text = path.read_text()
    alphabet = re.search(r"^alphabet (.*)$", text, re.M).group(1).split()
    words = [w for n in range(1, longest + 1) for w in itertools.product(alphabet, repeat=n)]
    table = {w: {} for w in words}
    body = re.sub(r"(?m)^output .*$", "", text)
    for rule in re.findall(r"^((?:Out_\w+)|Check|Valid) =", text, re.M):
        with tempfile.TemporaryDirectory() as folder:
            program, file = Path(folder, "p.brasp"), Path(folder, "words")
            program.write_text(body + f"\noutput {rule}\n")
            file.write_text("".join("".join(w) + "\n" for w in words))
            out = subprocess.run(["java", "-cp", classpath, "brasp.synthesis.EvaluateWords", program, file],
                                 capture_output=True, text=True, check=True).stdout.split()
        assert len(out) == len(words)
        for w, x in zip(words, out):
            table[w][rule] = x == "true"
    return alphabet, table


# -- the comparison -----------------------------------------------------------------------------------------------------

def outputs(values):
    return {name.removeprefix("Out_") for name, x in values.items() if name.startswith("Out_") and x}


def asked(table, word, generates):
    """What the reference asks after the word, as drasp verify reads it."""
    for i in range(1, len(word) + 1):
        if not table[word[:i]].get("Valid", True):
            return NOT_ASKED
        if generates and i < len(word) and table[word[:i]].get("Check", True) and word[i] not in outputs(table[word[:i]]):
            return NOT_ASKED
    return outputs(table[word]) if table[word].get("Check", True) else NOT_ASKED


def main():
    args = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    args.add_argument("--brasp", help="the class path of the brasp project")
    a = args.parse_args()
    wrong = 0
    for name, task, generates, longest in TASKS:
        path = HERE / name
        if path.suffix == ".brasp":
            if not a.brasp:
                print(f"{name}: skipped (needs --brasp)")
                continue
            alphabet, table = brasp_tables(path, longest, a.brasp)
        else:
            alphabet, table = crasp_tables(path, longest)
        count, bad = 0, []
        for word in table:
            mine = task(list(word))
            mine = mine if mine == NOT_ASKED else set() if mine is None else {mine}
            count += mine != NOT_ASKED
            if mine != asked(table, word, generates):
                bad.append((word, mine, asked(table, word, generates)))
        wrong += bool(bad)
        print(f"{name}: {len(table)} words of at most {longest} letters, {count} outputs asked, "
              + (f"{len(bad)} DIFFERENT, first {bad[0]}" if bad else "all as defined"))
    sys.exit(1 if wrong else 0)


if __name__ == "__main__":
    main()
