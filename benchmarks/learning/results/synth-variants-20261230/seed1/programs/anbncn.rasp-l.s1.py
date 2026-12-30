alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_c = x == 2
    b1 = shift_right(is_c, 1, default=0)
    is_b = x == 1
    b2 = b1 & is_b
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    n1 = cumsum(is_b)
    n2 = cumsum(is_c)
    b5 = n1 == n2
    b6 = b4 & b5
    is_a = x == 0
    b7 = indices(x) == 0
    b8 = is_a | b7
    n3 = cumsum(b8)
    b9 = n1 == n3
    b10 = b6 & b9
    return b10
