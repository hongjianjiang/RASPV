alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_d = x == 3
    n1 = cumsum(is_d)
    b1 = n1 == 1
    is_c = x == 2
    b2 = has_seen(is_c, full(x, 1))
    b3 = is_d & b2
    b4 = has_seen(b3, full(x, 1))
    b5 = ~b4
    b6 = b1 & b5
    is_a = x == 0
    b7 = has_seen(is_d, full(x, 1))
    b8 = is_a & b7
    b9 = has_seen(b8, full(x, 1))
    b10 = ~b9
    b11 = b6 & b10
    return b11
