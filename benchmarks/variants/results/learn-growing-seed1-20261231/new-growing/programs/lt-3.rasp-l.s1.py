alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_d = x == 3
    b1 = shift_right(is_d, 1, default=0)
    is_b = x == 1
    b2 = b1 & is_b
    b3 = has_seen(b2, full(x, 1))
    is_a = x == 0
    is_c = x == 2
    b4 = shift_right(is_b, 1, default=0)
    b5 = is_c & b4
    b6 = shift_right(b5, 1, default=0)
    b7 = is_a & b6
    b8 = has_seen(b7, full(x, 1))
    b9 = ~b8
    b10 = b3 | b9
    return b10
