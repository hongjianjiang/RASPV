alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_d = x == 3
    is_c = x == 2
    n1 = cumsum(is_c)
    n2 = cumsum(is_d)
    b1 = n1 <= n2
    b2 = is_d | b1
    b3 = indices(x) % 2 == 1
    b4 = b3 & is_c
    n3 = cumsum(b4)
    b5 = shift_right(is_d, 1, default=0)
    n4 = cumsum(b5)
    b6 = n3 <= n4
    b7 = b2 & b6
    return b7
