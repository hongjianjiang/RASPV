alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = is_b & b1
    b3 = has_seen(b2, full(x, 1))
    return b3
