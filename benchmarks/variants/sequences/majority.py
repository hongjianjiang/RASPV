# RASP-L. The letter that occurs more often so far, 1 for a and 2 for b, or 0 if both occur equally often.
alphabet = {"a": 0, "b": 1}


def accept(x):
    a = num_prev(x, full(x, 0))
    b = num_prev(x, full(x, 1))
    return where(a == b, full(x, 0), where(a > b, full(x, 1), full(x, 2)))
