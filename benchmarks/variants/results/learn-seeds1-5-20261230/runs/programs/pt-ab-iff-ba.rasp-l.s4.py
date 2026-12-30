alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    is_a = x == 0
    b1 = has_seen(is_a, full(x, 1))
    b2 = is_b & b1
    b3 = has_seen(b2, full(x, 1))
    b4 = b3 & is_a
    b5 = has_seen(b4, full(x, 1))
    b6 = has_seen(is_b, full(x, 1))
    b7 = is_a & b6
    b8 = has_seen(b7, full(x, 1))
    b9 = b8 & is_b
    b10 = has_seen(b9, full(x, 1))
    b11 = b5 | b10
    is_c = x == 2
    b12 = ~is_c
    n1 = num_prev(x, x)
    b13 = n1 <= 1
    b14 = b12 & b13
    n2 = cumsum(b14)
    b15 = n2 <= 1
    b16 = b11 | b15
    return b16
