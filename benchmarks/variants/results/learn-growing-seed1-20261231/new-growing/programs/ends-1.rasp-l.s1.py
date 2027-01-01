alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = b1 & is_a
    b3 = shift_right(b2, 1, default=0)
    b4 = is_a & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = indices(x) % 2 == 1
    b8 = b7 | is_a
    n1 = cumsum(b8)
    b9 = n1 == 1
    b10 = b1 & b9
    b11 = has_seen(b10, full(x, 1))
    b12 = b6 & b11
    return b12
