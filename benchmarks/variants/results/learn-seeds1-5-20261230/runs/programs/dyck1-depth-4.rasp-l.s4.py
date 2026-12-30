alphabet = {"a": 0, "b": 1}


def accept(x):
    b1 = indices(x) % 2 == 1
    is_b = x == 1
    n1 = cumsum(is_b)
    b2 = indices(x) == 0
    is_a = x == 0
    b3 = b2 | is_a
    n2 = cumsum(b3)
    b4 = n1 == n2
    b5 = b1 & b4
    n3 = cumsum(is_a)
    b6 = n3 + 1 <= n1
    b7 = has_seen(b6, full(x, 1))
    b8 = ~b7
    b9 = b5 & b8
    n4 = cumsum(b1)
    b10 = n4 <= 2
    b11 = is_b & b10
    b12 = has_seen(b11, full(x, 1))
    b13 = b9 & b12
    return b13
