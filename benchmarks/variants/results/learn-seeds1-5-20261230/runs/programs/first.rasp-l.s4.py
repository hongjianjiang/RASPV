alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    b1 = indices(x) == 0
    b2 = is_b & b1
    b3 = has_seen(b2, full(x, 1))
    return b3
