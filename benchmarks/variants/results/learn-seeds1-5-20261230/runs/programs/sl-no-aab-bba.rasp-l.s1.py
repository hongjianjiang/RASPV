alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = is_b & b1
    b3 = shift_right(b2, 1, default=0)
    b4 = is_a & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = shift_right(is_a, 1, default=0)
    b8 = b7 & is_a
    b9 = shift_right(b8, 1, default=0)
    b10 = is_b & b9
    b11 = has_seen(b10, full(x, 1))
    b12 = ~b11
    b13 = b6 & b12
    return b13
