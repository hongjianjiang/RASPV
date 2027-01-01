alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_c = x == 2
    b1 = shift_right(is_c, 1, default=0)
    b2 = is_c & b1
    b3 = has_seen(b2, full(x, 1))
    is_a = x == 0
    b4 = shift_right(is_a, 1, default=0)
    b5 = shift_right(b4, 1, default=0)
    is_b = x == 1
    b6 = shift_right(is_b, 1, default=0)
    b7 = b6 & is_c
    b8 = b5 & b7
    b9 = has_seen(b8, full(x, 1))
    b10 = ~b9
    b11 = b3 | b10
    return b11
