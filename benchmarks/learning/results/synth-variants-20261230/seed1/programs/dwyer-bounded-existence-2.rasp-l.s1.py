alphabet = {"n": 0, "p": 1, "q": 2}


def accept(x):
    is_p = x == 1
    n1 = cumsum(is_p)
    b1 = n1 <= 2
    return b1
