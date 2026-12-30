alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    is_b = x == 1
    b2 = b1 & is_b
    b3 = has_seen(b2, full(x, 1))
    b4 = shift_right(is_b, 1, default=0)
    b5 = b4 & is_a
    b6 = has_seen(b5, full(x, 1))
    b7 = b3 & b6
    n1 = cumsum(b2)
    n2 = cumsum(b5)
    b8 = n1 == n2
    b9 = b7 | b8
    return b9
