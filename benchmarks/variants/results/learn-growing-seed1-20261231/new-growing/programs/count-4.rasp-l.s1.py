alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_c = x == 2
    b1 = shift_right(is_c, 1, default=0)
    b2 = shift_right(b1, 1, default=0)
    n1 = cumsum(b2)
    is_d = x == 3
    n2 = cumsum(is_d)
    b3 = n1 <= n2
    n3 = cumsum(is_c)
    b4 = n3 <= n2 + n2
    b5 = b3 & b4
    b6 = n2 + 2 <= n3
    b7 = ~b6
    b8 = b5 & b7
    b9 = indices(x) % 2 == 0
    b10 = is_c & b9
    n4 = cumsum(b10)
    b11 = n4 <= n2
    b12 = b8 & b11
    return b12
