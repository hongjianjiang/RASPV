alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    b1 = n1 <= 2
    b2 = ~b1
    return b2
