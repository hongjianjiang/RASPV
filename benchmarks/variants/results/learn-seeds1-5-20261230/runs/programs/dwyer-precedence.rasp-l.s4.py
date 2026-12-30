alphabet = {"n": 0, "p": 1, "q": 2}


def accept(x):
    is_p = x == 1
    is_n = x == 0
    n1 = cumsum(is_n)
    n2 = indices(x) + 1
    b1 = n1 + 1 == n2
    b2 = is_p & b1
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    return b4
