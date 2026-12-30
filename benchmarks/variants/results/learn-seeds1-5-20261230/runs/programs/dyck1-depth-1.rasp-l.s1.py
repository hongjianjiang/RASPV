alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = ~b1
    b3 = shift_right(b2, 1, default=0)
    b4 = is_a & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = b1 & b6
    return b7
