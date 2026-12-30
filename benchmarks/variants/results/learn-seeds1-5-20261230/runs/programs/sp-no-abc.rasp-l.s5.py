alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_c = x == 2
    is_b = x == 1
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = is_b & b1
    b3 = has_seen(b2, full(x, 1))
    b4 = is_c & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = shift_right(b1, 1, default=0)
    b8 = is_b & b7
    b9 = has_seen(b8, full(x, 1))
    b10 = is_c & b9
    b11 = has_seen(b10, full(x, 1))
    b12 = ~b11
    b13 = b6 & b12
    b14 = shift_right(is_b, 1, default=0)
    b15 = indices(x) == 0
    b16 = is_a & b15
    b17 = shift_right(b16, 1, default=0)
    b18 = is_c & b17
    b19 = has_seen(b18, full(x, 1))
    b20 = b14 & b19
    b21 = has_seen(b20, full(x, 1))
    b22 = ~b21
    b23 = b13 & b22
    b24 = shift_right(is_c, 1, default=0)
    b25 = is_a | b24
    n1 = cumsum(is_c)
    n2 = num_prev(x, x)
    b26 = n1 <= n2
    b27 = b25 | b26
    b28 = b23 & b27
    return b28
