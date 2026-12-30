alphabet = {"n": 0, "p": 1, "q": 2}


def accept(x):
    is_p = x == 1
    n1 = cumsum(is_p)
    b1 = indices(x) == 0
    n2 = cumsum(b1)
    b2 = n1 + 1 <= n2
    return b2
