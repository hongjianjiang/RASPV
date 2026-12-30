alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_c = x == 2
    b1 = ~is_c
    n1 = num_prev(x, x)
    b2 = n1 <= 1
    b3 = b1 & b2
    n2 = cumsum(b3)
    b4 = n2 <= 1
    is_b = x == 1
    is_a = x == 0
    b5 = has_seen(is_a, full(x, 1))
    b6 = is_b & b5
    b7 = has_seen(b6, full(x, 1))
    b8 = has_seen(is_b, full(x, 1))
    b9 = is_a & b8
    b10 = has_seen(b9, full(x, 1))
    b11 = b7 & b10
    b12 = b4 | b11
    return b12
