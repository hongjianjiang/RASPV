alphabet = {"a": 0, "b": 1}


def accept(x):
    b1 = indices(x) % 2 == 1
    n1 = indices(x) + 1
    is_a = x == 0
    n2 = cumsum(is_a)
    b2 = n1 == n2
    b3 = b1 & b2
    return b3
