alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_d = x == 3
    is_c = x == 2
    b1 = shift_right(is_c, 1, default=0)
    b2 = shift_right(b1, 1, default=0)
    b3 = has_seen(b2, full(x, 1))
    b4 = is_d & b3
    n1 = cumsum(b4)
    b5 = n1 <= 1
    return b5
