alphabet = {"a": 0, "b": 1}


def accept(x):
    b1 = indices(x) % 2 == 1
    is_b = x == 1
    b2 = b1 | is_b
    b3 = shift_right(is_b, 1, default=0)
    is_a = x == 0
    b4 = shift_right(is_a, 1, default=0)
    b5 = has_seen(b4, full(x, 1))
    b6 = b3 & b5
    b7 = b2 & b6
    b8 = is_a & b1
    n1 = cumsum(b8)
    b9 = b1 & is_b
    n2 = cumsum(b9)
    b10 = n1 == n2
    b11 = ~b10
    b12 = b7 & b11
    b13 = b1 | is_a
    n3 = cumsum(b13)
    b14 = indices(x) == 0
    b15 = is_b | b14
    b16 = shift_right(b15, 1, default=0)
    n4 = cumsum(b16)
    b17 = n3 + 1 == n4
    b18 = ~b17
    b19 = b12 & b18
    n5 = cumsum(is_a)
    n6 = cumsum(is_b)
    b20 = n5 == n6 + n6
    b21 = ~b20
    b22 = shift_right(b21, 1, default=0)
    b23 = b19 & b22
    return b23
