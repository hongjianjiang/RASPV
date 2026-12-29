# RASP-L for Dyck-1: no prefix has more b than a, and the counts agree at the end.
alphabet = {"a": 0, "b": 1}


def accept(x):
    opens = num_prev(x, full(x, 0))
    closes = num_prev(x, full(x, 1))
    dead = has_seen(seq_map(closes, opens, lambda c, o: c > o), full(x, 1))
    return (opens == closes) & ~dead
