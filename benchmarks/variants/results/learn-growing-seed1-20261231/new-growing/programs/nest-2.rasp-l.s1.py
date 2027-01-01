alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    b1 = n1 == n2
    b2 = n1 + 1 == n2
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    b5 = b1 & b4
    b6 = n2 + 7 == n1
    b7 = has_seen(b6, full(x, 1))
    b8 = ~b7
    b9 = b5 & b8
    return b9
