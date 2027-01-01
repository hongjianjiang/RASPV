alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_c = x == 2
    is_a = x == 0
    n1 = cumsum(is_c)
    b1 = n1 == 2
    b2 = is_a & b1
    b3 = has_seen(b2, full(x, 1))
    b4 = is_c & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = shift_right(is_c, 1, default=0)
    b8 = is_c & b7
    b9 = has_seen(b8, full(x, 1))
    b10 = is_a & b9
    b11 = has_seen(b10, full(x, 1))
    b12 = is_c & b11
    b13 = has_seen(b12, full(x, 1))
    b14 = ~b13
    b15 = b6 & b14
    is_d = x == 3
    n2 = cumsum(is_d)
    b16 = n2 == 7
    b17 = ~b16
    b18 = b15 & b17
    b19 = is_a & b7
    n3 = cumsum(b19)
    b20 = n3 <= 2
    b21 = b18 & b20
    return b21
