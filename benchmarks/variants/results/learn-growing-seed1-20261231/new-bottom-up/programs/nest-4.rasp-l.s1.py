alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    b1 = n1 + 1 <= n2
    b2 = has_seen(b1, full(x, 1))
    b3 = ~b2
    b4 = shift_right(is_a, 1, default=0)
    b5 = is_a & b4
    b6 = shift_right(b5, 1, default=0)
    n3 = cumsum(b6)
    b7 = n3 <= 3
    b8 = b3 & b7
    is_c = x == 2
    b9 = is_c & b4
    n4 = cumsum(b9)
    b10 = n4 <= 3
    b11 = b8 & b10
    return b11
