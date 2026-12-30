alphabet = {"a": 0, "b": 1, "c": 2, "d": 3, "e": 4}


def accept(x):
    is_e = x == 4
    is_d = x == 3
    is_c = x == 2
    b1 = shift_right(is_c, 1, default=0)
    b2 = is_d & b1
    n1 = cumsum(b2)
    b3 = n1 == 1
    b4 = is_e & b3
    is_b = x == 1
    b5 = indices(x) == 0
    b6 = is_b | b5
    n2 = cumsum(b6)
    b7 = shift_right(is_b, 1, default=0)
    b8 = is_b | b7
    n3 = cumsum(b8)
    b9 = n2 == n3
    b10 = b4 & b9
    b11 = is_e | is_d
    b12 = has_seen(b11, full(x, 1))
    b13 = is_c & b12
    b14 = has_seen(b13, full(x, 1))
    b15 = ~b14
    b16 = b10 & b15
    is_a = x == 0
    b17 = ~is_a
    b18 = has_seen(b17, full(x, 1))
    b19 = is_a & b18
    b20 = has_seen(b19, full(x, 1))
    b21 = ~b20
    b22 = b16 & b21
    return b22
