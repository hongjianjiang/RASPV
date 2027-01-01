alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    b1 = indices(x) == 0
    b2 = is_a & b1
    b3 = has_seen(b2, full(x, 1))
    is_b = x == 1
    b4 = shift_right(is_a, 1, default=0)
    b5 = is_b & b4
    b6 = shift_right(b5, 1, default=0)
    b7 = is_a & b6
    b8 = b3 | b7
    return b8
