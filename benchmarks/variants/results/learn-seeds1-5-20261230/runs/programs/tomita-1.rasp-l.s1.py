alphabet = {"a": 0, "b": 1}


def accept(x):
    n1 = indices(x) + 1
    is_b = x == 1
    n2 = cumsum(is_b)
    b1 = n1 <= n2
    return b1
