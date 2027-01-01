alphabet = {"a": 0, "b": 1, "c": 2, "d": 3, "e": 4}


def accept(x):
    is_e = x == 4
    is_a = x == 0
    b1 = is_e | is_a
    is_c = x == 2
    b2 = shift_right(is_c, 1, default=0)
    b3 = b1 & b2
    b4 = has_seen(b3, full(x, 1))
    b5 = ~b4
    is_b = x == 1
    b6 = shift_right(is_b, 1, default=0)
    b7 = b6 & is_c
    b8 = has_seen(is_a, full(x, 1))
    b9 = b7 & b8
    b10 = has_seen(b9, full(x, 1))
    b11 = is_e & b10
    b12 = b5 & b11
    b13 = ~is_a
    b14 = has_seen(b13, full(x, 1))
    b15 = ~is_b
    b16 = b14 & b15
    b17 = has_seen(b16, full(x, 1))
    b18 = is_b & b17
    b19 = has_seen(b18, full(x, 1))
    b20 = ~b19
    b21 = b12 & b20
    b22 = ~is_e
    is_d = x == 3
    b23 = shift_right(is_d, 1, default=0)
    b24 = ~is_d
    b25 = b23 & b24
    b26 = has_seen(b25, full(x, 1))
    b27 = b22 & b26
    b28 = has_seen(b27, full(x, 1))
    b29 = ~b28
    b30 = b21 & b29
    return b30
