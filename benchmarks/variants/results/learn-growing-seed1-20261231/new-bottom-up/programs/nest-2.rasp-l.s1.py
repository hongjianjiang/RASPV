alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    b1 = indices(x) == 0
    b2 = is_b | b1
    n2 = cumsum(b2)
    b3 = n1 + 1 == n2
    n3 = cumsum(is_b)
    b4 = n1 + 1 <= n3
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = b3 & b6
    b8 = shift_right(is_b, 1, default=0)
    b9 = b8 & is_b
    b10 = shift_right(b9, 1, default=0)
    n4 = cumsum(b10)
    b11 = n4 <= 3
    b12 = b7 & b11
    return b12
