alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_c = x == 2
    is_b = x == 1
    is_a = x == 0
    b1 = has_seen(is_a, full(x, 1))
    b2 = is_b & b1
    b3 = has_seen(b2, full(x, 1))
    b4 = is_c & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = has_seen(is_c, full(x, 1))
    b7 = is_b & b6
    b8 = has_seen(b7, full(x, 1))
    b9 = is_a & b8
    b10 = has_seen(b9, full(x, 1))
    b11 = ~b10
    b12 = b5 & b11
    return b12
