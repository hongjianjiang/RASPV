alphabet = {"a": 0, "b": 1}


def accept(x):
    b1 = indices(x) == 0
    is_b = x == 1
    b2 = b1 & is_b
    b3 = has_seen(b2, full(x, 1))
    return b3
