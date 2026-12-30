alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_c = x == 2
    n1 = cumsum(is_c)
    is_d = x == 3
    n2 = cumsum(is_d)
    b1 = n1 == n2
    is_a = x == 0
    n3 = cumsum(is_a)
    is_b = x == 1
    n4 = cumsum(is_b)
    b2 = n3 == n4
    b3 = b1 & b2
    b4 = n1 + 1 == n2
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = b3 & b6
    b8 = n3 + 1 <= n4
    b9 = has_seen(b8, full(x, 1))
    b10 = ~b9
    b11 = b7 & b10
    return b11
