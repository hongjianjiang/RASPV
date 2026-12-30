alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    is_a = x == 0
    b1 = has_seen(is_a, full(x, 1))
    b2 = is_b & b1
    b3 = has_seen(b2, full(x, 1))
    is_c = x == 2
    b4 = b3 & is_c
    b5 = has_seen(b4, full(x, 1))
    b6 = shift_right(is_c, 1, default=0)
    b7 = is_b & b6
    b8 = has_seen(b7, full(x, 1))
    b9 = is_a & b8
    b10 = has_seen(b9, full(x, 1))
    b11 = ~b10
    b12 = b5 & b11
    b13 = shift_right(b6, 1, default=0)
    b14 = is_b & b13
    b15 = has_seen(b14, full(x, 1))
    b16 = is_a & b15
    b17 = has_seen(b16, full(x, 1))
    b18 = ~b17
    b19 = b12 & b18
    b20 = indices(x) == 0
    b21 = is_b | b20
    b22 = shift_right(b21, 1, default=0)
    n1 = cumsum(is_c)
    b23 = n1 == 1
    b24 = ~b23
    b25 = b22 & b24
    b26 = has_seen(b25, full(x, 1))
    b27 = b19 & b26
    return b27
