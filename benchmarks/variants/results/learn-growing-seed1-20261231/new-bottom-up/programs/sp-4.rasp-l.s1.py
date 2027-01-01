alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    is_c = x == 2
    b1 = has_seen(is_c, full(x, 1))
    b2 = is_a & b1
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    is_b = x == 1
    b5 = shift_right(is_b, 1, default=0)
    b6 = is_c & b5
    b7 = shift_right(b6, 1, default=0)
    b8 = has_seen(b7, full(x, 1))
    b9 = is_c & b8
    n1 = cumsum(b9)
    b10 = n1 <= 1
    b11 = b4 & b10
    n2 = cumsum(is_c)
    b12 = n2 <= 2
    b13 = indices(x) == 0
    b14 = ~is_b
    b15 = b13 & b14
    b16 = has_seen(b15, full(x, 1))
    b17 = b12 | b16
    b18 = b11 & b17
    return b18
