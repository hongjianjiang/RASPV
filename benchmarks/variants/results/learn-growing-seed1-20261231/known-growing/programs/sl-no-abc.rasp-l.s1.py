alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_c = x == 2
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = is_c & b1
    is_a = x == 0
    b3 = shift_right(is_a, 1, default=0)
    b4 = shift_right(b3, 1, default=0)
    b5 = b2 & b4
    b6 = has_seen(b5, full(x, 1))
    b7 = ~b6
    return b7
