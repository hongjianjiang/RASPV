alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = is_a & b1
    is_b = x == 1
    b3 = b1 & is_a
    b4 = shift_right(b3, 1, default=0)
    b5 = is_b & b4
    b6 = has_seen(b5, full(x, 1))
    b7 = ~b6
    b8 = b2 & b7
    return b8
