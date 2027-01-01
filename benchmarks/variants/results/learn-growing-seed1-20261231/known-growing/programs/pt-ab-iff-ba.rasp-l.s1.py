alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    is_a = x == 0
    b1 = has_seen(is_a, full(x, 1))
    b2 = is_b & b1
    b3 = has_seen(b2, full(x, 1))
    b4 = has_seen(is_b, full(x, 1))
    b5 = is_a & b4
    b6 = has_seen(b5, full(x, 1))
    b7 = ~b6
    b8 = b3 | b7
    b9 = ~b3
    b10 = b6 | b9
    b11 = b8 & b10
    return b11
