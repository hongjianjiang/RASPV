alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    b1 = ~is_b
    b2 = has_seen(b1, full(x, 1))
    b3 = is_b & b2
    b4 = has_seen(b3, full(x, 1))
    is_a = x == 0
    b5 = has_seen(is_a, full(x, 1))
    b6 = is_b & b5
    is_c = x == 2
    b7 = has_seen(is_c, full(x, 1))
    b8 = b6 & b7
    b9 = has_seen(b8, full(x, 1))
    b10 = ~b9
    b11 = b4 & b10
    return b11
