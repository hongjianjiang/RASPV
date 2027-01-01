alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_d = x == 3
    b1 = shift_right(is_d, 1, default=0)
    b2 = is_d & b1
    is_b = x == 1
    b3 = shift_right(is_b, 1, default=0)
    b4 = shift_right(b3, 1, default=0)
    b5 = b2 & b4
    b6 = has_seen(b5, full(x, 1))
    is_c = x == 2
    b7 = b3 & is_c
    b8 = shift_right(b7, 1, default=0)
    b9 = b8 & is_d
    b10 = shift_right(b9, 1, default=0)
    b11 = b10 & is_b
    b12 = has_seen(b11, full(x, 1))
    b13 = b6 | b12
    return b13
