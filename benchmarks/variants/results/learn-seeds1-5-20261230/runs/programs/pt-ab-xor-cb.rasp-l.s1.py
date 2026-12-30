alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    n1 = cumsum(is_a)
    is_c = x == 2
    n2 = cumsum(is_c)
    b2 = n1 <= n2 + n2
    b3 = b1 & b2
    b4 = has_seen(b3, full(x, 1))
    b5 = ~b4
    b6 = shift_right(is_c, 1, default=0)
    is_b = x == 1
    b7 = b6 & is_b
    n3 = cumsum(b7)
    b8 = b1 & is_b
    n4 = cumsum(b8)
    b9 = n3 == n4
    b10 = ~b9
    b11 = b5 & b10
    b12 = shift_right(b1, 1, default=0)
    b13 = is_c & b12
    b14 = has_seen(b13, full(x, 1))
    b15 = is_b & b14
    b16 = has_seen(b15, full(x, 1))
    b17 = ~b16
    b18 = b11 & b17
    b19 = is_c & b1
    b20 = has_seen(b19, full(x, 1))
    b21 = is_b & b20
    b22 = has_seen(b21, full(x, 1))
    b23 = ~b22
    b24 = b18 & b23
    return b24
