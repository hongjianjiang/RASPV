alphabet = {"a": 0, "b": 1}


def accept(x):
    b1 = indices(x) % 2 == 1
    is_b = x == 1
    is_a = x == 0
    b2 = shift_right(is_a, 1, default=0)
    b3 = ~b2
    b4 = is_b | b3
    b5 = shift_right(b4, 1, default=0)
    b6 = b1 & b5
    n1 = cumsum(is_b)
    n2 = cumsum(is_a)
    b7 = n1 == n2
    b8 = b6 & b7
    b9 = n2 + n2 == n1
    b10 = has_seen(b9, full(x, 1))
    b11 = ~b10
    b12 = b8 & b11
    b13 = shift_right(is_b, 1, default=0)
    n3 = cumsum(b13)
    b14 = n2 == n3
    b15 = has_seen(b14, full(x, 1))
    b16 = ~b15
    b17 = b12 & b16
    b18 = b2 & is_a
    b19 = shift_right(b18, 1, default=0)
    b20 = b19 & is_a
    b21 = shift_right(b20, 1, default=0)
    b22 = b21 & is_a
    n4 = cumsum(b22)
    b23 = n4 <= 5
    b24 = b17 & b23
    return b24
