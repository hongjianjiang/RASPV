alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    is_b = x == 1
    b1 = indices(x) == 0
    b2 = ~b1
    b3 = b2 & is_b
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
    b17 = indices(x) % 2 == 1
    n2 = cumsum(b17)
    b18 = shift_right(b9, 1, default=0)
    b19 = is_a | b18
    n3 = cumsum(b19)
    b20 = n2 <= n3
    b21 = b16 & b20
    b22 = indices(x) % 2 == 0
    b23 = shift_right(is_b, 1, default=0)
    b24 = b22 & b23
    b25 = b24 & b19
    b26 = has_seen(b25, full(x, 1))
    b27 = b21 & b26
    return b27
