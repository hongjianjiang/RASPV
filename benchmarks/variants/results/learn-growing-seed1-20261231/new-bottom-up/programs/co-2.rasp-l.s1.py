alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_d = x == 3
    is_b = x == 1
    b1 = ~is_b
    b2 = shift_right(is_b, 1, default=0)
    b3 = b1 & b2
    b4 = shift_right(b3, 1, default=0)
    b5 = is_d & b4
    b6 = has_seen(b5, full(x, 1))
    b7 = indices(x) == 0
    b8 = ~b7
    b9 = b8 & is_d
    b10 = shift_right(b9, 1, default=0)
    b11 = is_d | is_b
    b12 = b10 & b11
    b13 = has_seen(b12, full(x, 1))
    b14 = b6 & b13
    is_c = x == 2
    b15 = shift_right(is_c, 1, default=0)
    b16 = b2 | b15
    b17 = b16 & is_d
    b18 = has_seen(b17, full(x, 1))
    b19 = b14 & b18
    is_a = x == 0
    b20 = b2 & is_a
    n1 = cumsum(b20)
    b21 = n1 <= 2
    b22 = b19 & b21
    return b22
