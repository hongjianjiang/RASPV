#!/usr/bin/env python3
"""Writes the D-RASP programs with a symbol output and their references in this folder.

majority-huang and most-frequent-huang are the programs that Huang et al. (arXiv 2602.08857, appendix) give for
Majority and Most Frequent, with their matrices; the two programs of the paper for Most Frequent are the same. All
other programs are ours. Letters are named as C-RASP needs them: zero and one for 0 and 1, sep for <sep>, n0, n1, ...
for numbers.
"""

import json
import string
from pathlib import Path

HERE = Path(__file__).resolve().parent


# -- D-RASP -----------------------------------------------------------------------------------------------------

def coord(v, i): return {"coord": v, "at": i}
def const(x): return {"const": str(x)}
def ind(b): return {"ind": b}
def scale(k, e): return {"scale": str(k), "arg": e}
def add(*es): return {"sum": list(es)}
def ge(a, b): return {"ge": [a, b]}
def gt(a, b): return {"not": ge(b, a)}
def no(b): return {"not": b}
def both(*bs): return {"and": list(bs)}
def either(*bs): return {"or": list(bs)}
def token(i): return {"is": "token", "value": i}
ZERO = const(0)


def element(name, inputs, *parts):
    return {"element_wise_op": name, "inputs": inputs, "output": {"vector": list(parts)}}


def average(name, value):
    return {"aggregate": name, "selectors": [], "value": value}


def identity(variable, width, outputs, rows, factor=1):
    """project(variable): row r goes to the output rows[r], the other rows to none."""
    return {"input": variable, "matrix": [[str(factor) if rows.get(r) == x else "0" for x in outputs] for r in range(width)]}


def write(name, source, alphabet, ops, outputs, terms, positions=301):
    """One operation per line, as raspv writes it; ours have no bias."""
    head = {"format": "D-RASP", "version": 1, "source": source, "alphabet": alphabet, "positions": positions, "output": "",
            "symbols": {"outputs": outputs, "terms": terms, "bias": ["0"] * len(outputs)}}
    lines = [f"  {json.dumps(k)}: {json.dumps(v)}" for k, v in head.items()]
    body = ",\n".join("    " + json.dumps(op) for op in ops)
    (HERE / f"{name}.json").write_text("{\n" + ",\n".join(lines) + f',\n  "ops": [\n{body}\n  ]\n}}\n')


def reference(name, text):
    (HERE / name).write_text(text.strip() + "\n")


def positive(v, i): return gt(coord(v, i), ZERO)


# -- the programs of Huang et al. ---------------------------------------------------------------------------------

def most_frequent(name, letters):
    """a1 = aggregate(s=[], v=token); logits = project(a1, op=(inp==out), special_op=(uniform selection)), times 10,000."""
    alphabet = letters + ["sep"]
    outputs = letters + ["bos", "sep", "eos", "pad"]
    write(f"{name}-huang", "Huang et al. 2026, appendix", alphabet, [average("a1", "token")], outputs,
          [identity("a1", len(alphabet) + 1, outputs, {i + 1: x for i, x in enumerate(letters)}, 10000)])
    rules = [f"Out_{x} = " + " & ".join(f"C_{y} < C_{x}" for y in letters if y != x) for x in letters]
    reference(f"{name}.crasp", "\n".join([
        "// bos s sep answer: the letter that occurs most often in s, asked at sep where there is only one.",
        "ALPHABET: " + " ".join(alphabet), "",
        *rules, "Single = " + " | ".join(f"Out_{x}" for x in letters), "Check = sep & C_sep = 1 & Single", "",
        *[f"C_{x} = #{x}" for x in alphabet]]))


# -- one output per position ------------------------------------------------------------------------------------------

def most_frequent_so_far():
    letters = ["a", "b", "c"]
    write("most-frequent-so-far", "", letters, [average("seen", "token")], letters,
          [identity("seen", 4, letters, {1: "a", 2: "b", 3: "c"})])
    # The same outputs from averages of differences.
    pairs = [(1, 2), (1, 3), (2, 3)]
    wins = {"a": both(positive("lead", 0), positive("lead", 1)),
            "b": both(gt(ZERO, coord("lead", 0)), positive("lead", 2)),
            "c": both(gt(ZERO, coord("lead", 1)), gt(ZERO, coord("lead", 2)))}
    write("most-frequent-so-far-2", "", letters, [
        element("more", ["token"], *[add(ind(token(i)), scale(-1, ind(token(j)))) for i, j in pairs]), average("lead", "more"),
        element("wins", ["lead"], *[ind(wins[x]) for x in letters])],
        letters, [identity("wins", 3, letters, dict(enumerate(letters)))])
    reference("most-frequent-so-far.crasp", """
// The letter that occurs most often so far; no output where several do.
ALPHABET: a b c

Out_a = C_b < C_a & C_c < C_a
Out_b = C_a < C_b & C_c < C_b
Out_c = C_a < C_c & C_b < C_c

C_a = #a
C_b = #b
C_c = #c
""")


def dyck_labels():
    letters, outputs = ["l", "r"], ["T", "P", "F"]
    def labels(height, broken): return [
        ind(both(no(broken), ge(ZERO, height))), ind(both(no(broken), gt(height, ZERO))), ind(broken)]
    write("dyck-labels", "", letters, [
        element("step", ["token"], add(ind(token(1)), scale(-1, ind(token(2))))), average("height", "step"),
        element("below", ["height"], ind(gt(ZERO, coord("height", 0)))), average("broken", "below"),
        element("label", ["height", "broken"], *labels(coord("height", 0), positive("broken", 0)))],
        outputs, [identity("label", 3, outputs, dict(enumerate(outputs)))])
    # The same outputs from the shares of l and r, with the order of the cases in the logits.
    write("dyck-labels-2", "", letters, [
        average("share", "token"), element("more_r", ["share"], ind(gt(coord("share", 2), coord("share", 1)))),
        average("ever", "more_r"),
        element("case", ["share", "ever"], ind(positive("ever", 0)), ind(gt(coord("share", 1), coord("share", 2))))],
        outputs, [{"input": "case", "matrix": [["0", "0", "4"], ["0", "2", "0"]]}])
    # T wins if neither case holds: a bias of 1.
    path = HERE / "dyck-labels-2.json"
    path.write_text(path.read_text().replace('"bias": ["0", "0", "0"]', '"bias": ["1", "0", "0"]'))
    reference("dyck-labels.crasp", """
// The labels of Dyck-1 as in the published Transformer Programs: T for a balanced word, P for a word that can still
// be completed, F for any other.
ALPHABET: l r

Less = C_l < C_r
Ok = C_less = 0
Out_T = Ok & C_l = C_r
Out_P = Ok & C_r < C_l
Out_F = !Ok

C_l = #l
C_r = #r
C_less = #Less
""")


def position_parity():
    outputs = ["odd", "even"]
    def mod(r): return {"mod": {"index": "pos"}, "modulus": 2, "residue": r}
    write("position-parity", "", ["a", "b"], [element("parity", ["pos"], ind(mod(1)), ind(mod(0)))], outputs,
          [identity("parity", 2, outputs, dict(enumerate(outputs)))])
    # The same outputs from the residue modulo 4.
    def mod4(r): return {"mod": {"index": "pos"}, "modulus": 4, "residue": r}
    write("position-parity-2", "", ["a", "b"], [element("four", ["pos"], *[ind(mod4(r)) for r in range(4)])], outputs,
          [{"input": "four", "matrix": [["0", "1"], ["1", "0"], ["0", "1"], ["1", "0"]]}])
    reference("position-parity.crasp", """
// Whether the number of letters so far is odd. C-RASP counts positions from 0.
ALPHABET: a b

Out_odd = %2 = 0
Out_even = %2 = 1
""")


def last_of_kind():
    reference("last-of-kind.brasp", """
# The last letter among a and b so far; c is skipped. No output before the first a or b.
alphabet a b c

is_a = symbol a
is_b = symbol b
is_c = symbol c
last_a = rightmost(is_a@j | is_b@j, is_a@j)
last_b = rightmost(is_a@j | is_b@j, is_b@j)
Out_a = is_a | is_c & last_a
Out_b = is_b | is_c & last_b

output Out_a
""")
    # The same outputs from the letter before the run of c; last-of-kind.json and last-of-kind-2.json are the
    # translations of both by `raspv drasp symbols`.
    reference("last-of-kind-2.brasp", """
# The last letter among a and b so far, read from the last letter other than c.
alphabet a b c

start = bos
is_a = symbol a
is_c = symbol c
before_a = rightmost(!is_c@j, is_a@j)
before_start = rightmost(!is_c@j, start@j)
Out_a = is_a | is_c & before_a
Out_b = !start & !is_a & (!is_c | !before_a & !before_start)

output Out_a
""")


# -- programs that read their own output ---------------------------------------------------------------------------------

def sort(n):
    letters = list(string.ascii_lowercase[:n])
    alphabet, outputs = letters + ["sep"], letters + ["eos"]
    def signed(i): return add(ind(both(token(i), no(positive("seen", n + 1)))), scale(-1, ind(both(token(i), positive("seen", n + 1)))))
    def first(k): return ind(both(*([positive("left", k)] if k < n else []), *[no(positive("left", j)) for j in range(k)]))
    write(f"sort-{n}", "", alphabet, [
        average("seen", "token"), element("signed", ["token", "seen"], *[signed(i + 1) for i in range(n)]),
        average("left", "signed"), element("next", ["left"], *[first(k) for k in range(n + 1)])],
        outputs, [identity("next", n + 1, outputs, dict(enumerate(outputs)))])
    more = {x: f"Written_{x} < Given_{x}" for x in letters}
    out = []
    for k, x in enumerate(letters):
        out.append(f"Out_{x} = " + " & ".join([more[x]] + [f"!({more[y]})" for y in letters[:k]]))
    out.append("Out_eos = " + " & ".join(f"!({more[y]})" for y in letters))
    reference(f"sort-{n}.crasp", "\n".join([
        "// s sep sorted(s) eos, with repeated letters: the next letter is the smallest one that occurs more often in s",
        "// than after sep.", "ALPHABET: " + " ".join(alphabet), "",
        "Check = 0 < Seps", "Valid = Seps <= 1", *[f"In_{x} = {x} & !Check" for x in letters],
        *[f"Back_{x} = {x} & Check" for x in letters], *out, "", "Seps = #sep",
        *[f"Given_{x} = #In_{x}" for x in letters], *[f"Written_{x} = #Back_{x}" for x in letters]]))


def count(n):
    """bos i j sep i i+1 ... j eos for i < j < n."""
    numbers = [f"n{i}" for i in range(n)]
    alphabet, outputs = numbers + ["sep"], numbers + ["eos"]
    def here(i): return positive("seen", i + 1)
    def larger(k): return either(*[here(i) for i in range(k + 1, n)]) if k + 1 < n else False
    def give(x):
        smallest = both(token(n + 1), here(x), *[no(here(i)) for i in range(x)])
        return ind(either(smallest, *([both(token(x), larger(x - 1))] if x > 0 else [])))
    end = ind(either(*[both(token(i + 1), no(larger(i))) for i in range(n)]))
    write(f"count-{n}", "", alphabet, [
        average("seen", "token"), element("next", ["token", "seen"], *[give(x) for x in range(n)], end)],
        outputs, [identity("next", n + 1, outputs, dict(enumerate(outputs)))])
    # The bounds are the letters at the positions 1 and 2; C-RASP remembers them by counts.
    def up(i): return " | ".join(f"0 < Second_{j}" for j in range(i + 1, n)) or "Len < 0"
    rules = [f"From_{i} = n{i} & Len = 1" for i in range(n)] + [f"To_{i} = n{i} & Len = 2" for i in range(n)]
    order = " | ".join(f"(0 < First_{i} & 0 < Second_{j})" for i in range(n) for j in range(i + 1, n))
    rules += ["Number = " + " | ".join(numbers), "Check = 0 < Seps",
              f"Valid = (Len = 1 & Number) | (Len = 2 & Number) | (3 <= Len & Check & ({order}) & Seps = 1 & Early = 1)",
              "AtThree = sep & Len = 3"]
    for i in range(n):
        step = f" | (n{i - 1} & ({up(i - 1)}))" if i > 0 else ""
        rules.append(f"Out_n{i} = (sep & 0 < First_{i}){step}")
    rules.append("Out_eos = " + " | ".join(f"(n{i} & !({up(i)}))" for i in range(n)))
    reference(f"count-{n}.crasp", "\n".join([
        f"// i j sep i i+1 ... j eos for i < j < {n}: a finite set of words.", "ALPHABET: " + " ".join(alphabet), "",
        "True = 0 = 0", *rules, "", "Len = #True", "Seps = #sep", "Early = #AtThree", *[f"First_{i} = #From_{i}" for i in range(n)],
        *[f"Second_{i} = #To_{i}" for i in range(n)]]))


def unique_reverse(n):
    """s sep reverse(s) eos for s without repeated letters."""
    letters = list(string.ascii_lowercase[:n])
    alphabet, outputs = letters + ["sep"], letters + ["eos"]
    d = n + 2
    sep = n + 1
    def was(k): return gt(coord("back", k), ZERO)
    # Input pairs (letter or sep, the token before it), up to the first sep.
    pairs = [ind(both(token(t), was(p), no(gt(coord("before", sep), ZERO)))) for t in range(1, d) for p in range(d - 1)]
    def pair(t, p): return positive("pairs", (t - 1) * (d - 1) + p)
    def give(p): return ind(either(*[both(token(t), pair(t, p)) for t in range(1, d)]))
    write(f"unique-reverse-{n}", "", alphabet, [
        {"select": "one_back", "query": "pos", "key": "pos", "logits": {"shift": 1}},
        {"aggregate": "back", "selectors": ["one_back"], "value": "token"}, average("before", "back"),
        element("pair", ["token", "back", "before"], *pairs), average("pairs", "pair"),
        element("next", ["token", "pairs"], *[give(i + 1) for i in range(n)], give(0))],
        outputs, [identity("next", n + 1, outputs, dict(enumerate(outputs)))])
    rules = ["Check = 0 < Seps"] + [f"In_{x} = {x} & !Check" for x in letters] + ["End = sep & Seps = 1"]
    follow = lambda x: [f"{x}_{y}" for y in letters if y != x] + [f"{x}_end"]
    names = []
    for x in letters:
        for y in letters + ["end"]:
            if y != x:
                here = "End" if y == "end" else f"In_{y}"
                rules.append(f"Pair_{x}_{y} = {here} & 1 <= #<(1) In_{x}")
                names.append(f"{x}_{y}")
    for x in letters:
        rules.append(f"Out_{x} = (sep & 0 < N_{x}_end)" + "".join(f" | ({y} & 0 < N_{x}_{y})" for y in letters if y != x))
    rules.append("Out_eos = !(" + " | ".join(f"Out_{x}" for x in letters) + ")")
    rules.append("Valid = Seps <= 1" + "".join(f" & Given_{x} <= 1" for x in letters))
    reference(f"unique-reverse-{n}.crasp", "\n".join([
        "// s sep reverse(s) eos for s without repeated letters: a finite set of words.",
        "ALPHABET: " + " ".join(alphabet), "", *rules, "", "Seps = #sep", *[f"Given_{x} = #In_{x}" for x in letters],
        *[f"N_{p} = #Pair_{p}" for p in names]]))


most_frequent("majority", ["zero", "one"])
most_frequent("most-frequent", list(string.ascii_lowercase))
most_frequent_so_far()
dyck_labels()
position_parity()
last_of_kind()
for size in (2, 3, 4):
    sort(size)
for size in (5, 8):
    count(size)
unique_reverse(4)
