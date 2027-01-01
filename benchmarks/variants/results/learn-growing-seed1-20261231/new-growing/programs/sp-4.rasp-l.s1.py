alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    is_c = x == 2
    b1 = has_seen(is_c, full(x, 1))
    b2 = is_a & b1
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    is_b = x == 1
    b5 = shift_right(is_b, 1, default=0)
    b6 = is_c & b5
    b7 = shift_right(b6, 1, default=0)
    b8 = has_seen(b7, full(x, 1))
    b9 = is_c & b8
    n1 = cumsum(b9)
    b10 = n1 <= 1
    b11 = b4 & b10
    b12 = indices(x) == 0
    b13 = ~is_b
    b14 = b12 & b13
    b15 = has_seen(b14, full(x, 1))
    n2 = cumsum(is_c)
    b16 = n2 <= 2
    b17 = b15 | b16
    b18 = b11 & b17
    b19 = shift_right(is_c, 1, default=0)
    b20 = shift_right(b19, 1, default=0)
    b21 = has_seen(is_b, full(x, 1))
    b22 = is_c & b21
    b23 = shift_right(b22, 1, default=0)
    b24 = b20 & b23
    b25 = has_seen(b24, full(x, 1))
    b26 = is_c & b25
    b27 = has_seen(b26, full(x, 1))
    b28 = ~b27
    b29 = b18 & b28
    return b29
