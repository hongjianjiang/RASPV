# RASP-L. Dyck-1, a opens and b closes: 1 if the word so far is balanced, 2 if it can still become so, 0 if not.
alphabet = {"a": 0, "b": 1}


def accept(x):
    opens = cumsum(x == 0)
    closes = cumsum(x == 1)
    failed = has_seen(seq_map(closes, opens, lambda c, o: c > o), full(x, 1))
    return where(failed, full(x, 0), where(opens == closes, full(x, 1), full(x, 2)))
