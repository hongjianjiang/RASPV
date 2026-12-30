alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    b1 = indices(x) == 0
    n2 = cumsum(b1)
    b2 = n1 + 1 <= n2
    is_b = x == 1
    n3 = cumsum(is_b)
    b3 = n3 + 1 == n2
    b4 = b2 | b3
    b5 = has_seen(is_a, full(x, 1))
    b6 = is_b & b5
    b7 = has_seen(b6, full(x, 1))
    b8 = b7 & is_a
    b9 = has_seen(b8, full(x, 1))
    b10 = b4 | b9
    b11 = has_seen(is_b, full(x, 1))
    b12 = is_a & b11
    b13 = has_seen(b12, full(x, 1))
    b14 = is_b & b13
    b15 = has_seen(b14, full(x, 1))
    b16 = b10 | b15
    return b16
