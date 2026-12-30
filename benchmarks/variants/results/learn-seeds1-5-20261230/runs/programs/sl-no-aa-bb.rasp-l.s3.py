alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = b1 & is_b
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    is_a = x == 0
    b5 = shift_right(is_a, 1, default=0)
    b6 = b5 & is_a
    b7 = has_seen(b6, full(x, 1))
    b8 = ~b7
    b9 = b4 & b8
    return b9
