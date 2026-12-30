alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    b1 = n1 <= n2
    b2 = shift_right(is_b, 1, default=0)
    n3 = cumsum(b2)
    b3 = n1 <= n3
    b4 = has_seen(b3, full(x, 1))
    b5 = ~b4
    b6 = b1 & b5
    return b6
