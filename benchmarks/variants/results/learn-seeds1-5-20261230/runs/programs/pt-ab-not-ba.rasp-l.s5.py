alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    b1 = has_seen(is_b, full(x, 1))
    is_a = x == 0
    b2 = has_seen(is_a, full(x, 1))
    b3 = b1 & b2
    b4 = is_a & b1
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = b3 & b6
    return b7
