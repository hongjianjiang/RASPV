alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = shift_right(b1, 1, default=0)
    b3 = has_seen(b2, full(x, 1))
    is_d = x == 3
    is_a = x == 0
    b4 = has_seen(is_a, full(x, 1))
    b5 = is_d & b4
    b6 = b3 & b5
    b7 = has_seen(b6, full(x, 1))
    is_c = x == 2
    b8 = is_c & b4
    b9 = shift_right(b8, 1, default=0)
    b10 = ~is_c
    b11 = b9 & b10
    b12 = has_seen(b11, full(x, 1))
    b13 = b7 & b12
    b14 = shift_right(is_a, 1, default=0)
    b15 = shift_right(b14, 1, default=0)
    b16 = has_seen(b15, full(x, 1))
    b17 = b2 & b16
    b18 = has_seen(b17, full(x, 1))
    b19 = b13 & b18
    b20 = indices(x) == 0
    b21 = ~b20
    b22 = shift_right(b21, 1, default=0)
    b23 = is_c & b22
    b24 = has_seen(b23, full(x, 1))
    b25 = is_d & b24
    b26 = has_seen(b25, full(x, 1))
    b27 = b19 & b26
    return b27
