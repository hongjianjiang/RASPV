alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    n2 = cumsum(b1)
    b2 = n1 <= n2
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    return b4
