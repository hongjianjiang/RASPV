alphabet = {"a": 0, "b": 1, "c": 2, "d": 3, "e": 4}


def accept(x):
    is_e = x == 4
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    is_c = x == 2
    b2 = b1 & is_c
    n1 = cumsum(b2)
    b3 = n1 == 1
    b4 = is_e & b3
    is_a = x == 0
    b5 = ~is_a
    b6 = has_seen(b5, full(x, 1))
    b7 = is_a & b6
    b8 = has_seen(b7, full(x, 1))
    b9 = ~b8
    b10 = b4 & b9
    is_d = x == 3
    b11 = is_e | is_d
    b12 = has_seen(b11, full(x, 1))
    b13 = is_c & b12
    b14 = has_seen(b13, full(x, 1))
    b15 = ~b14
    b16 = b10 & b15
    b17 = ~b1
    b18 = shift_right(is_d, 1, default=0)
    b19 = is_e & b18
    b20 = has_seen(b19, full(x, 1))
    b21 = b17 & b20
    b22 = b16 & b21
    return b22
