alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = b1 & is_b
    is_a = x == 0
    n1 = cumsum(is_a)
    n2 = cumsum(is_b)
    b3 = n1 == n2 + n2
    b4 = b2 | b3
    b5 = shift_right(b1, 1, default=0)
    b6 = has_seen(b5, full(x, 1))
    b7 = shift_right(b6, 1, default=0)
    b8 = has_seen(is_a, full(x, 1))
    b9 = b7 & b8
    b10 = b4 & b9
    b11 = indices(x) % 2 == 1
    b12 = is_a | b11
    n3 = cumsum(b12)
    b13 = is_b | b1
    b14 = shift_right(b13, 1, default=0)
    n4 = cumsum(b14)
    b15 = n3 + 1 == n4
    b16 = ~b15
    b17 = b10 & b16
    b18 = n1 + n1 == n2
    b19 = shift_right(b18, 1, default=0)
    b20 = ~b19
    b21 = b17 & b20
    return b21
