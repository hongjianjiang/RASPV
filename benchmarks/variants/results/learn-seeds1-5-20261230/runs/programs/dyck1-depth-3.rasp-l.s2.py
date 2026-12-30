alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    b1 = indices(x) == 0
    b2 = is_a & b1
    b3 = has_seen(b2, full(x, 1))
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    b4 = n1 == n2
    b5 = b3 & b4
    b6 = n1 + 1 == n2
    b7 = has_seen(b6, full(x, 1))
    b8 = ~b7
    b9 = b5 & b8
    b10 = is_b | b1
    n3 = cumsum(b10)
    b11 = indices(x) % 2 == 1
    n4 = cumsum(b11)
    b12 = n3 + 1 == n4
    b13 = has_seen(b12, full(x, 1))
    b14 = ~b13
    b15 = b9 & b14
    return b15
