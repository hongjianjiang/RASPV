alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = is_b & b1
    b3 = has_seen(b2, full(x, 1))
    is_c = x == 2
    b4 = shift_right(is_c, 1, default=0)
    b5 = b4 & is_b
    b6 = has_seen(b5, full(x, 1))
    b7 = b3 | b6
    return b7
