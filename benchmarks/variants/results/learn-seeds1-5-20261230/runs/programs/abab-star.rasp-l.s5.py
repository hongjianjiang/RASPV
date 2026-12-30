alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = has_seen(b1, full(x, 1))
    b3 = is_b & b2
    b4 = indices(x) % 2 == 0
    b5 = is_b & b4
    b6 = has_seen(b5, full(x, 1))
    b7 = ~b6
    b8 = b3 & b7
    return b8
