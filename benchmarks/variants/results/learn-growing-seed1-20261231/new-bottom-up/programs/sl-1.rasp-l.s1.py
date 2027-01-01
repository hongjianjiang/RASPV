alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_b = x == 1
    is_c = x == 2
    b1 = shift_right(is_c, 1, default=0)
    b2 = is_b & b1
    b3 = shift_right(b2, 1, default=0)
    b4 = is_b & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    is_a = x == 0
    b7 = indices(x) == 0
    b8 = b7 & is_b
    b9 = shift_right(b8, 1, default=0)
    b10 = is_c & b9
    b11 = has_seen(b10, full(x, 1))
    b12 = is_a & b11
    b13 = has_seen(b12, full(x, 1))
    b14 = ~b13
    b15 = b6 & b14
    b16 = shift_right(is_b, 1, default=0)
    b17 = shift_right(b16, 1, default=0)
    b18 = is_c & b17
    n1 = cumsum(b18)
    b19 = n1 <= 2
    b20 = b15 & b19
    return b20
