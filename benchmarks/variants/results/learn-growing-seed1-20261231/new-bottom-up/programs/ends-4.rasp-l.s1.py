alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    is_a = x == 0
    n1 = cumsum(is_a)
    b1 = n1 == 1
    b2 = is_b & b1
    b3 = has_seen(b2, full(x, 1))
    is_c = x == 2
    n2 = cumsum(is_c)
    b4 = n2 <= 1
    b5 = is_b & b4
    b6 = has_seen(b5, full(x, 1))
    b7 = b3 & b6
    b8 = indices(x) == 0
    b9 = b8 & is_c
    b10 = shift_right(b9, 1, default=0)
    b11 = is_a & b10
    b12 = has_seen(b11, full(x, 1))
    b13 = b7 & b12
    b14 = shift_right(is_a, 1, default=0)
    b15 = is_c & b14
    b16 = shift_right(b15, 1, default=0)
    b17 = is_c & b16
    b18 = has_seen(b17, full(x, 1))
    b19 = ~b18
    b20 = b13 & b19
    return b20
