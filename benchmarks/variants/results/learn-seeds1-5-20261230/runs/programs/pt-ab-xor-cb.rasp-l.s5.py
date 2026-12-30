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
    is_b = x == 1
    b6 = shift_right(is_c, 1, default=0)
    b7 = is_b & b6
    n3 = cumsum(b7)
    b8 = is_b & b1
    n4 = cumsum(b8)
    b9 = n3 == n4
    b10 = ~b9
    b11 = b5 & b10
    b12 = is_a | b1
    b13 = shift_right(b12, 1, default=0)
    b14 = is_c & b13
    b15 = has_seen(b14, full(x, 1))
    b16 = is_b & b15
    b17 = has_seen(b16, full(x, 1))
    b18 = ~b17
    b19 = b11 & b18
    b20 = has_seen(is_a, full(x, 1))
    b21 = is_c & b20
    b22 = shift_right(b21, 1, default=0)
    b23 = ~b22
    b24 = ~is_b
    b25 = b23 | b24
    b26 = b19 & b25
    return b26
