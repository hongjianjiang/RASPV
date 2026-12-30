alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    b1 = indices(x) % 2 == 1
    b2 = is_a & b1
    return b2
