alphabet = {"n": 0, "p": 1, "q": 2}


def accept(x):
    n1 = indices(x) + 1
    is_p = x == 1
    n2 = cumsum(is_p)
    b1 = n1 <= n2
    return b1
