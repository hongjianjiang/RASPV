alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_c = x == 2
    n1 = cumsum(is_c)
    b1 = n1 <= 3
    b2 = ~b1
    b3 = shift_right(is_c, 1, default=0)
    n2 = cumsum(b3)
    b4 = n2 <= 3
    b5 = ~b4
    b6 = is_c & b5
    b7 = has_seen(b6, full(x, 1))
    b8 = ~b7
    b9 = b2 & b8
    return b9
