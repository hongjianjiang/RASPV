alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_c = x == 2
    b1 = shift_right(is_c, 1, default=0)
    b2 = has_seen(b1, full(x, 1))
    n1 = num_prev(x, x)
    is_a = x == 0
    n2 = cumsum(is_a)
    b3 = n1 == n2
    b4 = b2 & b3
    return b4
