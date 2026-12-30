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
    n3 = num_prev(x, x)
    b6 = shift_right(is_b, 1, default=0)
    n4 = cumsum(b6)
    b7 = n3 <= n4
    b8 = has_seen(b7, full(x, 1))
    b9 = ~b8
    b10 = b5 & b9
    n5 = cumsum(b1)
    b11 = n5 <= 2
    b12 = is_b & b11
    b13 = has_seen(b12, full(x, 1))
    b14 = b10 & b13
    return b14
