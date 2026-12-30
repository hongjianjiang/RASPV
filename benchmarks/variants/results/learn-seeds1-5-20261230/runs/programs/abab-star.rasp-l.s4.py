alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    is_a = x == 0
    b2 = b1 & is_a
    b3 = shift_right(b2, 1, default=0)
    b4 = indices(x) % 2 == 1
    b5 = is_a & b4
    b6 = has_seen(b5, full(x, 1))
    b7 = ~b6
    b8 = b3 & b7
    return b8
