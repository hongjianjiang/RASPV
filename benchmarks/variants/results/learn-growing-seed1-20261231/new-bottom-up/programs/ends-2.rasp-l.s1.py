alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_c = x == 2
    is_b = x == 1
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = b1 & is_c
    b3 = shift_right(b2, 1, default=0)
    b4 = is_b & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = is_c & b6
    return b7
