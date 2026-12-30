alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = shift_right(b1, 1, default=0)
    is_b = x == 1
    b3 = shift_right(is_b, 1, default=0)
    is_c = x == 2
    b4 = b3 & is_c
    b5 = b2 & b4
    b6 = has_seen(b5, full(x, 1))
    return b6
