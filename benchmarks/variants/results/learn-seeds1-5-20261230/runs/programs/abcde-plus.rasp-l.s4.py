alphabet = {"a": 0, "b": 1, "c": 2, "d": 3, "e": 4}


def accept(x):
    is_e = x == 4
    is_d = x == 3
    b1 = has_seen(is_d, full(x, 1))
    b2 = is_e & b1
    is_a = x == 0
    b3 = indices(x) == 0
    b4 = is_a & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = b2 & b5
    is_c = x == 2
    b7 = is_d | is_e
    b8 = has_seen(b7, full(x, 1))
    b9 = is_c & b8
    b10 = has_seen(b9, full(x, 1))
    b11 = ~b10
    b12 = b6 & b11
    is_b = x == 1
    b13 = shift_right(is_b, 1, default=0)
    b14 = ~is_b
    b15 = b13 & b14
    b16 = has_seen(b15, full(x, 1))
    b17 = is_b & b16
    b18 = has_seen(b17, full(x, 1))
    b19 = ~b18
    b20 = b12 & b19
    b21 = shift_right(is_a, 1, default=0)
    b22 = has_seen(is_b, full(x, 1))
    b23 = b21 & b22
    n1 = cumsum(b23)
    b24 = n1 == 1
    b25 = b20 & b24
    return b25
