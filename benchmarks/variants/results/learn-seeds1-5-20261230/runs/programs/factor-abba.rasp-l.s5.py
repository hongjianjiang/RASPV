alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = is_b & b1
    n1 = cumsum(b2)
    b3 = n1 == 1
    b4 = is_a & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b3
    b7 = is_a & b6
    b8 = has_seen(b7, full(x, 1))
    b9 = b5 & b8
    b10 = indices(x) % 2 == 1
    b11 = b10 & b1
    b12 = shift_right(is_a, 1, default=0)
    b13 = shift_right(b12, 1, default=0)
    b14 = is_a | b13
    b15 = b11 & b14
    b16 = has_seen(b15, full(x, 1))
    b17 = b9 & b16
    n2 = num_prev(x, x)
    b18 = indices(x) % 2 == 0
    b19 = is_b & b18
    n3 = cumsum(b19)
    b20 = n2 + 1 == n3
    b21 = ~b20
    b22 = b17 & b21
    return b22
