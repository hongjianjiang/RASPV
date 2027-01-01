alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_c = x == 2
    b1 = shift_right(is_c, 1, default=0)
    b2 = is_c & b1
    b3 = has_seen(b2, full(x, 1))
    is_a = x == 0
    b4 = shift_right(is_a, 1, default=0)
    is_b = x == 1
    b5 = b4 & is_b
    b6 = shift_right(b5, 1, default=0)
    b7 = is_c & b6
    b8 = has_seen(b7, full(x, 1))
    b9 = ~b8
    b10 = b3 | b9
    return b10
