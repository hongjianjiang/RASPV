alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    b1 = n1 <= n2
    n3 = num_prev(x, x)
    b2 = n1 + 1 == n3
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    b5 = b1 & b4
    b6 = indices(x) % 2 == 0
    b7 = indices(x) == 0
    b8 = shift_right(b7, 1, default=0)
    b9 = b6 | b8
    n4 = cumsum(b9)
    b10 = shift_right(is_a, 1, default=0)
    n5 = cumsum(b10)
    b11 = n4 + 1 <= n5
    b12 = has_seen(b11, full(x, 1))
    b13 = ~b12
    b14 = b5 & b13
    return b14
