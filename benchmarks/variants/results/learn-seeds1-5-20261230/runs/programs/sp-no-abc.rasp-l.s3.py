alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_c = x == 2
    is_b = x == 1
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = is_a | b1
    b3 = shift_right(b2, 1, default=0)
    b4 = is_b & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = is_c & b5
    b7 = has_seen(b6, full(x, 1))
    b8 = ~b7
    b9 = b1 & is_c
    b10 = shift_right(b9, 1, default=0)
    b11 = is_c & b10
    b12 = has_seen(b11, full(x, 1))
    b13 = is_b & b12
    b14 = has_seen(b13, full(x, 1))
    b15 = ~b14
    b16 = b8 & b15
    return b16
