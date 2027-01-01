alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    b1 = ~is_a
    is_b = x == 1
    n1 = cumsum(is_b)
    n2 = cumsum(is_a)
    b2 = n1 == n2
    b3 = b1 & b2
    b4 = n2 + 1 <= n1
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = b3 & b6
    b8 = shift_right(is_b, 1, default=0)
    b9 = b8 & is_b
    b10 = shift_right(b9, 1, default=0)
    n3 = cumsum(b10)
    b11 = indices(x) == 0
    is_c = x == 2
    b12 = b11 | is_c
    n4 = cumsum(b12)
    b13 = n3 <= n4
    b14 = b7 & b13
    return b14
