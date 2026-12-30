alphabet = {"a": 0, "b": 1}


def accept(x):
    b1 = indices(x) % 2 == 1
    is_b = x == 1
    n1 = cumsum(is_b)
    is_a = x == 0
    b2 = indices(x) == 0
    b3 = is_a | b2
    n2 = cumsum(b3)
    b4 = n1 == n2
    b5 = b1 & b4
    n3 = cumsum(is_a)
    n4 = num_prev(x, x)
    b6 = n3 + 1 == n4
    b7 = has_seen(b6, full(x, 1))
    b8 = ~b7
    b9 = b5 & b8
    n5 = cumsum(b1)
    b10 = n5 <= 2
    b11 = is_b & b10
    b12 = has_seen(b11, full(x, 1))
    b13 = b9 & b12
    return b13
