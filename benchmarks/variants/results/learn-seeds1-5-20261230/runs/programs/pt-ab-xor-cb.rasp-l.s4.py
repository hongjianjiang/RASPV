alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    is_c = x == 2
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = b1 | is_a
    b3 = shift_right(b2, 1, default=0)
    b4 = is_c & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = is_b & b5
    b7 = has_seen(b6, full(x, 1))
    b8 = ~b7
    b9 = shift_right(is_c, 1, default=0)
    b10 = is_b & b9
    n1 = cumsum(b10)
    b11 = b1 & is_b
    n2 = cumsum(b11)
    b12 = n1 == n2
    b13 = ~b12
    b14 = b8 & b13
    b15 = b9 | is_c
    b16 = shift_right(b15, 1, default=0)
    b17 = is_a & b16
    b18 = has_seen(b17, full(x, 1))
    b19 = is_b & b18
    b20 = has_seen(b19, full(x, 1))
    b21 = ~b20
    b22 = b14 & b21
    b23 = b1 & is_a
    b24 = shift_right(b23, 1, default=0)
    b25 = has_seen(b24, full(x, 1))
    n3 = cumsum(b25)
    b26 = n3 == 1
    b27 = ~b26
    b28 = b22 & b27
    return b28
