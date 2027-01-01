alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    n1 = cumsum(is_b)
    b1 = indices(x) % 2 == 0
    b2 = indices(x) == 0
    b3 = shift_right(b2, 1, default=0)
    b4 = b1 | b3
    n2 = cumsum(b4)
    b5 = n1 <= n2
    b6 = indices(x) % 2 == 1
    is_a = x == 0
    n3 = cumsum(is_a)
    b7 = n3 + n3 == n1
    b8 = ~b7
    b9 = b6 | b8
    b10 = b5 & b9
    b11 = ~b2
    b12 = b11 & is_a
    b13 = has_seen(b12, full(x, 1))
    b14 = b1 | b13
    b15 = b10 & b14
    return b15
