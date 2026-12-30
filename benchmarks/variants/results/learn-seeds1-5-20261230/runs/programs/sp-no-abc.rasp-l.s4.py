alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_c = x == 2
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    is_b = x == 1
    b2 = b1 & is_b
    b3 = has_seen(b2, full(x, 1))
    b4 = is_c & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = shift_right(b1, 1, default=0)
    b8 = is_b & b7
    b9 = has_seen(b8, full(x, 1))
    b10 = is_c & b9
    b11 = has_seen(b10, full(x, 1))
    b12 = ~b11
    b13 = b6 & b12
    b14 = has_seen(is_a, full(x, 1))
    b15 = is_b & b14
    b16 = has_seen(b15, full(x, 1))
    b17 = ~b16
    b18 = ~is_c
    b19 = b17 | b18
    b20 = b13 & b19
    b21 = shift_right(is_b, 1, default=0)
    n1 = cumsum(is_b)
    b22 = n1 <= 1
    b23 = b21 & b22
    b24 = shift_right(b23, 1, default=0)
    b25 = ~b24
    b26 = b20 & b25
    return b26
