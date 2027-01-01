alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    n1 = cumsum(is_b)
    is_c = x == 2
    n2 = cumsum(is_c)
    b1 = n1 == n2
    is_a = x == 0
    n3 = cumsum(is_a)
    b2 = n3 == n1
    b3 = b1 & b2
    b4 = shift_right(is_b, 1, default=0)
    b5 = b4 & is_a
    b6 = has_seen(b5, full(x, 1))
    b7 = ~b6
    b8 = b3 & b7
    b9 = shift_right(is_c, 1, default=0)
    b10 = ~is_c
    b11 = b9 & b10
    b12 = has_seen(b11, full(x, 1))
    b13 = ~b12
    b14 = b8 & b13
    return b14
