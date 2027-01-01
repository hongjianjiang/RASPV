alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    b1 = ~is_b
    is_c = x == 2
    b2 = has_seen(is_c, full(x, 1))
    b3 = is_b & b2
    b4 = has_seen(b3, full(x, 1))
    b5 = ~b4
    b6 = b1 | b5
    b7 = indices(x) == 0
    b8 = b1 | b7
    is_a = x == 0
    b9 = shift_right(is_a, 1, default=0)
    b10 = ~b9
    b11 = b10 | is_b
    b12 = shift_right(b11, 1, default=0)
    b13 = b8 | b12
    b14 = b6 & b13
    return b14
