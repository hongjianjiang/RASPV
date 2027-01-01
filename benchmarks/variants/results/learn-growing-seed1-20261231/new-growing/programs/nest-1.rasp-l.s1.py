alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    b1 = n1 == n2
    b2 = n1 + 1 == n2
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    b5 = b1 & b4
    b6 = shift_right(is_a, 1, default=0)
    b7 = b6 & is_a
    b8 = shift_right(b7, 1, default=0)
    b9 = b8 & is_a
    b10 = shift_right(b9, 1, default=0)
    b11 = b10 & is_a
    n3 = cumsum(b11)
    b12 = n3 <= 3
    b13 = b5 & b12
    return b13
