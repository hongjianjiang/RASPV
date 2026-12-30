alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_c = x == 2
    is_b = x == 1
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = is_a | b1
    b3 = shift_right(b2, 1, default=0)
    b4 = is_b & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = is_c & b5
    b7 = has_seen(b6, full(x, 1))
    b8 = ~b7
    b9 = has_seen(is_a, full(x, 1))
    b10 = is_b & b9
    b11 = has_seen(b10, full(x, 1))
    b12 = ~b11
    b13 = ~is_c
    b14 = b12 | b13
    b15 = b8 & b14
    b16 = shift_right(is_c, 1, default=0)
    b17 = is_a | b16
    n1 = cumsum(is_c)
    n2 = num_prev(x, x)
    b18 = n1 <= n2
    b19 = b17 | b18
    b20 = b15 & b19
    return b20
