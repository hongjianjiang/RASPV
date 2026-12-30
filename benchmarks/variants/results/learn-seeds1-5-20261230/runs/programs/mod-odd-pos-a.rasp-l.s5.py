alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    b1 = indices(x) % 2 == 0
    b2 = is_b & b1
    n1 = cumsum(b2)
    b3 = indices(x) == 0
    n2 = cumsum(b3)
    b4 = n1 + 1 <= n2
    return b4
