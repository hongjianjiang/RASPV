alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    b1 = n1 + 1 == n2
    b2 = has_seen(b1, full(x, 1))
    b3 = ~b2
    b4 = n2 + 8 <= n1
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = b3 & b6
    return b7
