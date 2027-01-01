alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_c = x == 2
    b1 = shift_right(is_c, 1, default=0)
    b2 = shift_right(b1, 1, default=0)
    is_b = x == 1
    b3 = shift_right(is_b, 1, default=0)
    b4 = b3 & is_b
    b5 = b2 & b4
    b6 = has_seen(b5, full(x, 1))
    b7 = ~b6
    b8 = b3 & is_c
    b9 = shift_right(b8, 1, default=0)
    b10 = b9 & is_c
    b11 = shift_right(b10, 1, default=0)
    is_a = x == 0
    b12 = b11 & is_a
    b13 = has_seen(b12, full(x, 1))
    b14 = ~b13
    b15 = b7 & b14
    return b15
