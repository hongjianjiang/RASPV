alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_d = x == 3
    b1 = shift_right(is_d, 1, default=0)
    is_b = x == 1
    b2 = b1 & is_b
    b3 = shift_right(b2, 1, default=0)
    b4 = b3 & is_b
    b5 = shift_right(b4, 1, default=0)
    b6 = b5 & is_b
    b7 = has_seen(b6, full(x, 1))
    b8 = ~b7
    return b8
