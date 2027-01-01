alphabet = {"a": 0, "b": 1}


def accept(x):
    b1 = indices(x) % 4 == 3
    b2 = indices(x) % 2 == 1
    is_b = x == 1
    b3 = shift_right(is_b, 1, default=0)
    is_a = x == 0
    b4 = b3 | is_a
    b5 = b2 & b4
    b6 = has_seen(b5, full(x, 1))
    b7 = ~b6
    b8 = b1 & b7
    return b8
