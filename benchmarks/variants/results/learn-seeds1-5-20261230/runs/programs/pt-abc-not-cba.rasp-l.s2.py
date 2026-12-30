alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    n1 = num_prev(x, x)
    b1 = n1 <= 1
    is_b = x == 1
    is_a = x == 0
    b2 = has_seen(is_a, full(x, 1))
    b3 = is_b & b2
    b4 = has_seen(b3, full(x, 1))
    b5 = b1 & b4
    b6 = has_seen(b5, full(x, 1))
    is_c = x == 2
    b7 = shift_right(is_c, 1, default=0)
    b8 = is_b & b7
    b9 = has_seen(b8, full(x, 1))
    b10 = is_a & b9
    b11 = has_seen(b10, full(x, 1))
    b12 = ~b11
    b13 = b6 & b12
    b14 = has_seen(is_b, full(x, 1))
    b15 = is_c & b14
    b16 = has_seen(b15, full(x, 1))
    b17 = b13 & b16
    b18 = has_seen(is_c, full(x, 1))
    b19 = is_b & b18
    b20 = has_seen(b19, full(x, 1))
    b21 = ~b20
    b22 = ~is_a
    b23 = b21 | b22
    b24 = b17 & b23
    return b24
