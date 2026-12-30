alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    b1 = n2 <= n1
    b2 = n1 + 1 <= n2
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    b5 = b1 & b4
    is_c = x == 2
    n3 = cumsum(is_c)
    is_d = x == 3
    n4 = cumsum(is_d)
    b6 = n3 + 1 <= n4
    b7 = has_seen(b6, full(x, 1))
    b8 = ~b7
    b9 = b5 & b8
    b10 = n1 + n3 <= n2 + n4
    b11 = b9 & b10
    return b11
