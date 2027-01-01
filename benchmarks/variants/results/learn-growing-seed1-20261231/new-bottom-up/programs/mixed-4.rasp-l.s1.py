alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = b1 & is_a
    b3 = shift_right(b2, 1, default=0)
    b4 = is_b & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = is_b | b5
    b7 = shift_right(is_b, 1, default=0)
    b8 = ~b7
    b9 = is_a & b8
    n1 = cumsum(b9)
    b10 = n1 == 1
    b11 = ~b10
    b12 = has_seen(b11, full(x, 1))
    b13 = b6 & b12
    b14 = indices(x) == 0
    b15 = shift_right(b14, 1, default=0)
    b16 = is_b & b15
    b17 = has_seen(b16, full(x, 1))
    b18 = has_seen(b2, full(x, 1))
    b19 = b17 | b18
    b20 = b13 & b19
    b21 = is_b & b7
    b22 = shift_right(b21, 1, default=0)
    b23 = b22 | b18
    b24 = b20 & b23
    return b24
