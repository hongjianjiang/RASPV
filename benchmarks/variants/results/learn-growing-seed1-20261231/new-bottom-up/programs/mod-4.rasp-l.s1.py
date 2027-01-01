alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    b1 = indices(x) % 2 == 0
    b2 = is_b & b1
    is_a = x == 0
    b3 = shift_right(is_a, 1, default=0)
    b4 = is_a & b3
    n1 = cumsum(b4)
    b5 = n1 == 1
    b6 = b2 | b5
    b7 = indices(x) == 0
    b8 = ~b7
    b9 = b1 & b8
    b10 = shift_right(b9, 1, default=0)
    n2 = cumsum(b10)
    b11 = n2 == 3
    b12 = ~b11
    b13 = b6 & b12
    b14 = b7 | is_a
    b15 = shift_right(b14, 1, default=0)
    b16 = is_a & b15
    b17 = has_seen(b16, full(x, 1))
    b18 = is_a & b17
    n3 = cumsum(b18)
    b19 = n3 == 1
    b20 = ~b19
    b21 = b13 & b20
    b22 = shift_right(is_b, 1, default=0)
    b23 = ~b22
    b24 = shift_right(b23, 1, default=0)
    b25 = is_b & b24
    n4 = cumsum(b25)
    b26 = n4 == 1
    b27 = shift_right(b26, 1, default=0)
    b28 = ~b27
    b29 = b21 & b28
    return b29
