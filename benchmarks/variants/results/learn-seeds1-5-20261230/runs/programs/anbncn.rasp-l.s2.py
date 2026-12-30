alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    n1 = cumsum(is_b)
    is_c = x == 2
    n2 = cumsum(is_c)
    b1 = n1 == n2
    b2 = shift_right(is_c, 1, default=0)
    b3 = is_b & b2
    b4 = has_seen(b3, full(x, 1))
    b5 = ~b4
    b6 = b1 & b5
    b7 = indices(x) == 0
    is_a = x == 0
    b8 = b7 | is_a
    n3 = cumsum(b8)
    b9 = n1 == n3
    b10 = b6 & b9
    return b10
