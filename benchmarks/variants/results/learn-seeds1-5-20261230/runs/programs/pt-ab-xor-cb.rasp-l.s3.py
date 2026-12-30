alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_c = x == 2
    b1 = shift_right(is_c, 1, default=0)
    is_a = x == 0
    b2 = has_seen(is_a, full(x, 1))
    b3 = b1 & b2
    b4 = has_seen(b3, full(x, 1))
    b5 = ~b4
    b6 = shift_right(b1, 1, default=0)
    n1 = cumsum(b6)
    b7 = shift_right(is_a, 1, default=0)
    is_b = x == 1
    b8 = b7 & is_b
    n2 = cumsum(b8)
    b9 = n1 == n2
    b10 = ~b9
    b11 = b5 & b10
    b12 = is_a & b6
    b13 = has_seen(b12, full(x, 1))
    b14 = is_b & b13
    b15 = has_seen(b14, full(x, 1))
    b16 = ~b15
    b17 = b11 & b16
    b18 = has_seen(is_b, full(x, 1))
    b19 = b17 & b18
    return b19
