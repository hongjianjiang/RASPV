alphabet = {"a": 0, "b": 1}


def accept(x):
    b1 = indices(x) == 0
    is_a = x == 0
    b2 = b1 & is_a
    b3 = has_seen(b2, full(x, 1))
    is_b = x == 1
    n1 = cumsum(is_b)
    n2 = cumsum(is_a)
    b4 = n1 == n2
    b5 = b3 & b4
    b6 = shift_right(is_b, 1, default=0)
    n3 = cumsum(b6)
    b7 = n2 == n3
    b8 = has_seen(b7, full(x, 1))
    b9 = ~b8
    b10 = b5 & b9
    b11 = b1 | is_b
    n4 = cumsum(b11)
    b12 = indices(x) % 2 == 1
    n5 = cumsum(b12)
    b13 = n4 + 1 <= n5
    b14 = has_seen(b13, full(x, 1))
    b15 = ~b14
    b16 = b10 & b15
    return b16
