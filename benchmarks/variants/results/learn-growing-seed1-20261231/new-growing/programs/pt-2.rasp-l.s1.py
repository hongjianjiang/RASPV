alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    is_b = x == 1
    b2 = b1 | is_b
    b3 = has_seen(b2, full(x, 1))
    b4 = is_a & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = has_seen(b1, full(x, 1))
    b7 = has_seen(is_b, full(x, 1))
    b8 = is_a & b7
    b9 = b6 & b8
    b10 = has_seen(b9, full(x, 1))
    b11 = ~b10
    b12 = b5 & b11
    return b12
