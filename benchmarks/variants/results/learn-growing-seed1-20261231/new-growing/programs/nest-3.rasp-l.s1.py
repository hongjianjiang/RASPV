alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_b = x == 1
    n1 = cumsum(is_b)
    is_a = x == 0
    n2 = cumsum(is_a)
    b1 = n1 == n2
    b2 = n2 + 1 <= n1
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    b5 = b1 & b4
    b6 = shift_right(is_b, 1, default=0)
    b7 = b6 & is_b
    b8 = shift_right(b7, 1, default=0)
    b9 = b8 & is_b
    n3 = cumsum(b9)
    b10 = n3 <= 3
    b11 = b5 & b10
    return b11
