alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    is_b = x == 1
    b2 = b1 & is_b
    b3 = shift_right(b2, 1, default=0)
    b4 = is_a & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = shift_right(is_b, 1, default=0)
    b7 = b6 & is_a
    b8 = shift_right(b7, 1, default=0)
    b9 = is_b & b8
    b10 = has_seen(b9, full(x, 1))
    b11 = ~b10
    b12 = b5 & b11
    return b12
