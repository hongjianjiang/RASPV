alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_c = x == 2
    n1 = cumsum(is_c)
    b1 = n1 == 4
    return b1
