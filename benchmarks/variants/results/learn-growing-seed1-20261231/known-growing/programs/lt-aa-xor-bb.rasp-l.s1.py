alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = b1 & is_b
    b3 = has_seen(b2, full(x, 1))
    is_a = x == 0
    b4 = shift_right(is_a, 1, default=0)
    b5 = is_a & b4
    b6 = has_seen(b5, full(x, 1))
    b7 = ~b6
    b8 = b3 & b7
    b9 = ~b3
    b10 = b6 & b9
    b11 = b8 | b10
    return b11
