alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = ~b1
    b3 = b2 & is_b
    n1 = cumsum(b3)
    b4 = n1 <= 2
    b5 = ~b4
    is_a = x == 0
    b6 = is_b & b1
    b7 = shift_right(b6, 1, default=0)
    b8 = is_a & b7
    b9 = has_seen(b8, full(x, 1))
    b10 = is_b & b9
    b11 = has_seen(b10, full(x, 1))
    b12 = b5 | b11
    return b12
