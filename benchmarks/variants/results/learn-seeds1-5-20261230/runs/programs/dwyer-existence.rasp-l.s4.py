alphabet = {"n": 0, "p": 1, "q": 2}


def accept(x):
    is_p = x == 1
    b1 = has_seen(is_p, full(x, 1))
    return b1
