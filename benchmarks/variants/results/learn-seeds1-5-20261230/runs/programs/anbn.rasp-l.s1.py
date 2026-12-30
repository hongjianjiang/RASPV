alphabet = {"a": 0, "b": 1}


def accept(x):
    n1 = num_prev(x, x)
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    n2 = cumsum(b1)
    b2 = n1 == n2
    is_b = x == 1
    b3 = shift_right(is_b, 1, default=0)
    b4 = is_a & b3
    b5 = shift_right(b4, 1, default=0)
    b6 = has_seen(b5, full(x, 1))
    b7 = ~b6
    b8 = b2 & b7
    return b8
