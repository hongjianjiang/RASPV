alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = b1 & is_b
    n1 = cumsum(b2)
    b3 = n1 == 1
    b4 = is_a & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = indices(x) == 0
    b7 = ~b6
    b8 = b7 & is_b
    b9 = shift_right(b8, 1, default=0)
    b10 = is_b & b9
    b11 = has_seen(b10, full(x, 1))
    b12 = is_a & b11
    b13 = has_seen(b12, full(x, 1))
    b14 = b5 & b13
    b15 = shift_right(is_a, 1, default=0)
    b16 = shift_right(b15, 1, default=0)
    b17 = is_a | b16
    b18 = indices(x) % 2 == 1
    b19 = b1 & b18
    b20 = b17 & b19
    b21 = has_seen(b20, full(x, 1))
    b22 = b14 & b21
    n2 = num_prev(x, x)
    b23 = indices(x) % 2 == 0
    b24 = b23 & is_b
    n3 = cumsum(b24)
    b25 = n2 + 1 == n3
    b26 = ~b25
    b27 = b22 & b26
    return b27
