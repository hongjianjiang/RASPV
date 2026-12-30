alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = is_a & b1
    b3 = shift_right(b2, 1, default=0)
    b4 = has_seen(b3, full(x, 1))
    b5 = ~b4
    n1 = num_prev(x, x)
    b6 = shift_right(is_a, 1, default=0)
    n2 = cumsum(b6)
    b7 = n1 == n2
    b8 = b5 & b7
    return b8
