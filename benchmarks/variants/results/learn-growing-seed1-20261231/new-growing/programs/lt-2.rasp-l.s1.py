alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_d = x == 3
    b1 = shift_right(is_d, 1, default=0)
    is_c = x == 2
    b2 = b1 & is_c
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    b5 = shift_right(is_c, 1, default=0)
    is_a = x == 0
    b6 = b5 & is_a
    b7 = shift_right(b1, 1, default=0)
    b8 = b6 & b7
    b9 = has_seen(b8, full(x, 1))
    b10 = b4 | b9
    return b10
