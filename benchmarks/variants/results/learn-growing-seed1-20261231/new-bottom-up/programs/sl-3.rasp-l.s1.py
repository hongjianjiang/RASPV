alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_b = x == 1
    is_d = x == 3
    b1 = shift_right(is_d, 1, default=0)
    b2 = b1 & is_b
    b3 = shift_right(b2, 1, default=0)
    b4 = is_b & b3
    b5 = has_seen(b4, full(x, 1))
    n1 = cumsum(b5)
    b6 = n1 <= 1
    return b6
