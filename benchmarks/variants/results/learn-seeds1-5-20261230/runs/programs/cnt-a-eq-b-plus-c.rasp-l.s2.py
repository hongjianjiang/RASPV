alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    is_c = x == 2
    n3 = cumsum(is_c)
    b1 = n1 == n2 + n3
    return b1
