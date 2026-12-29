# As dyck-1.py, but more b than a is only ruled out at the last letter, not in every prefix.
alphabet = {"a": 0, "b": 1}


def accept(x):
    opens = num_prev(x, full(x, 0))
    closes = num_prev(x, full(x, 1))
    return (opens == closes) & ~(closes > opens)
