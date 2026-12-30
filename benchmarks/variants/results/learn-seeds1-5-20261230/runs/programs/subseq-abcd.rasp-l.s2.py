alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_c = x == 2
    is_a = x == 0
    b1 = has_seen(is_a, full(x, 1))
    b2 = is_c & b1
    b3 = has_seen(b2, full(x, 1))
    is_d = x == 3
    b4 = b3 & is_d
    b5 = has_seen(b4, full(x, 1))
    is_b = x == 1
    b6 = is_b & b1
    b7 = has_seen(b6, full(x, 1))
    b8 = is_c & b7
    b9 = has_seen(b8, full(x, 1))
    b10 = b5 & b9
    b11 = has_seen(is_b, full(x, 1))
    b12 = is_c & b11
    b13 = has_seen(b12, full(x, 1))
    b14 = b13 & is_d
    b15 = has_seen(b14, full(x, 1))
    b16 = b10 & b15
    b17 = shift_right(is_b, 1, default=0)
    b18 = ~b17
    b19 = is_a | is_d
    b20 = b18 & b19
    b21 = has_seen(b20, full(x, 1))
    b22 = b16 & b21
    return b22
