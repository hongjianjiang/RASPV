alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    is_b = x == 1
    b2 = b1 | is_b
    b3 = has_seen(b2, full(x, 1))
    b4 = is_a & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = has_seen(is_b, full(x, 1))
    b7 = is_a & b6
    b8 = has_seen(b7, full(x, 1))
    b9 = ~b8
    n1 = cumsum(is_a)
    b10 = n1 == 1
    b11 = b9 | b10
    b12 = b5 & b11
    return b12
