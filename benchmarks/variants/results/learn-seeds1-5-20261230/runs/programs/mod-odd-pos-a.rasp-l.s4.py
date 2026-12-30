alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    b1 = indices(x) % 2 == 0
    b2 = b1 | is_a
    n2 = cumsum(b2)
    b3 = n1 == n2
    return b3
