alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_d = x == 3
    is_c = x == 2
    is_a = x == 0
    b1 = has_seen(is_a, full(x, 1))
    b2 = is_c & b1
    b3 = has_seen(b2, full(x, 1))
    b4 = is_d & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = shift_right(is_a, 1, default=0)
    b7 = shift_right(b6, 1, default=0)
    b8 = has_seen(b7, full(x, 1))
    is_b = x == 1
    b9 = shift_right(is_b, 1, default=0)
    b10 = shift_right(b9, 1, default=0)
    b11 = b8 & b10
    b12 = has_seen(b11, full(x, 1))
    b13 = b5 & b12
    b14 = shift_right(is_c, 1, default=0)
    b15 = indices(x) == 0
    b16 = ~b15
    b17 = b16 & is_b
    b18 = shift_right(b17, 1, default=0)
    b19 = has_seen(b18, full(x, 1))
    b20 = b14 & b19
    b21 = has_seen(b20, full(x, 1))
    b22 = b13 & b21
    b23 = is_c | b15
    b24 = shift_right(b23, 1, default=0)
    b25 = is_a & b24
    b26 = has_seen(b25, full(x, 1))
    n1 = cumsum(b26)
    b27 = n1 == 1
    b28 = ~b27
    b29 = b22 & b28
    return b29
