alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    n1 = cumsum(is_b)
    is_a = x == 0
    n2 = cumsum(is_a)
    b1 = n1 == n2
    return b1
