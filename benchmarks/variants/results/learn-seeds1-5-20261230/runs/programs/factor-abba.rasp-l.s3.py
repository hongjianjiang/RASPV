alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    is_b = x == 1
    b1 = indices(x) == 0
    b2 = ~b1
    b3 = is_b & b2
    b4 = shift_right(b3, 1, default=0)
    b5 = is_b & b4
    n1 = cumsum(b5)
    b6 = n1 == 1
    b7 = is_a & b6
    b8 = has_seen(b7, full(x, 1))
    b9 = shift_right(is_a, 1, default=0)
    b10 = b9 & is_b
    b11 = shift_right(b10, 1, default=0)
    b12 = is_b & b11
    b13 = has_seen(b12, full(x, 1))
    b14 = is_a & b13
    b15 = has_seen(b14, full(x, 1))
    b16 = b8 & b15
    b17 = shift_right(b9, 1, default=0)
    b18 = is_a | b17
    b19 = indices(x) % 2 == 0
    b20 = shift_right(is_b, 1, default=0)
    b21 = b19 & b20
    b22 = b18 & b21
    b23 = has_seen(b22, full(x, 1))
    b24 = b16 & b23
    b25 = indices(x) % 2 == 1
    n2 = cumsum(b25)
    b26 = shift_right(b20, 1, default=0)
    b27 = is_b & b26
    n3 = cumsum(b27)
    b28 = n2 == n3
    b29 = ~b28
    b30 = b24 & b29
    return b30
