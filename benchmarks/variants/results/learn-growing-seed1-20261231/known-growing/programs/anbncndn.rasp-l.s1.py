alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    b1 = indices(x) % 4 == 3
    is_b = x == 1
    b2 = shift_right(is_b, 1, default=0)
    b3 = ~b2
    b4 = b1 & b3
    is_a = x == 0
    b5 = shift_right(is_a, 1, default=0)
    b6 = b5 & is_b
    b7 = has_seen(b6, full(x, 1))
    b8 = b4 & b7
    n1 = cumsum(is_b)
    is_c = x == 2
    n2 = cumsum(is_c)
    b9 = n1 == n2
    b10 = b8 & b9
    b11 = has_seen(is_b, full(x, 1))
    b12 = is_a & b11
    b13 = has_seen(b12, full(x, 1))
    b14 = ~b13
    b15 = b10 & b14
    n3 = cumsum(is_a)
    is_d = x == 3
    n4 = cumsum(is_d)
    b16 = n3 == n4
    b17 = b15 & b16
    b18 = ~is_d
    b19 = has_seen(is_c, full(x, 1))
    b20 = is_b & b19
    b21 = b20 | is_d
    b22 = has_seen(b21, full(x, 1))
    b23 = b18 & b22
    b24 = has_seen(b23, full(x, 1))
    b25 = ~b24
    b26 = b17 & b25
    return b26
