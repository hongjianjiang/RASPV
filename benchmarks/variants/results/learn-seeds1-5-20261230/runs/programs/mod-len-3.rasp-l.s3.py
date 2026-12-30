alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    b1 = indices(x) % 2 == 1
    b2 = is_b | b1
    b3 = shift_right(is_b, 1, default=0)
    b4 = b3 | is_b
    b5 = shift_right(b4, 1, default=0)
    b6 = b2 & b5
    is_a = x == 0
    b7 = shift_right(is_a, 1, default=0)
    b8 = shift_right(b7, 1, default=0)
    b9 = is_b & b8
    b10 = has_seen(b9, full(x, 1))
    b11 = b1 | b3
    b12 = b10 & b11
    b13 = b6 & b12
    b14 = is_a & b1
    n1 = cumsum(b14)
    b15 = b1 & is_b
    n2 = cumsum(b15)
    b16 = n1 == n2
    b17 = ~b16
    b18 = b13 & b17
    b19 = indices(x) % 2 == 0
    b20 = b7 | is_b
    b21 = shift_right(b20, 1, default=0)
    b22 = b19 & b21
    n3 = cumsum(b22)
    b23 = n3 == 3
    b24 = ~b23
    b25 = b18 & b24
    return b25
