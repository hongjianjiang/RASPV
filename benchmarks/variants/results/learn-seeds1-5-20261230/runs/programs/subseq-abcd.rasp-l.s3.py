alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_c = x == 2
    is_b = x == 1
    b1 = has_seen(is_b, full(x, 1))
    b2 = is_c & b1
    b3 = has_seen(b2, full(x, 1))
    is_d = x == 3
    b4 = b3 & is_d
    b5 = has_seen(b4, full(x, 1))
    b6 = ~is_b
    b7 = shift_right(is_b, 1, default=0)
    b8 = b6 & b7
    is_a = x == 0
    b9 = shift_right(is_a, 1, default=0)
    b10 = has_seen(b9, full(x, 1))
    b11 = b8 & b10
    b12 = has_seen(b11, full(x, 1))
    b13 = b5 & b12
    b14 = shift_right(b9, 1, default=0)
    b15 = has_seen(b14, full(x, 1))
    b16 = is_c & b15
    b17 = has_seen(b16, full(x, 1))
    b18 = b13 & b17
    b19 = shift_right(b7, 1, default=0)
    b20 = has_seen(is_a, full(x, 1))
    b21 = b19 & b20
    b22 = has_seen(b21, full(x, 1))
    b23 = b18 & b22
    return b23
