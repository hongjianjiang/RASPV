alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    b1 = ~is_b
    b2 = indices(x) == 0
    b3 = b1 | b2
    n1 = cumsum(b3)
    b4 = shift_right(is_b, 1, default=0)
    b5 = is_b | b4
    n2 = cumsum(b5)
    b6 = n1 <= n2
    b7 = indices(x) % 2 == 0
    is_a = x == 0
    n3 = cumsum(is_a)
    n4 = cumsum(is_b)
    b8 = n3 <= n4
    b9 = b7 | b8
    b10 = b6 & b9
    b11 = indices(x) % 2 == 1
    b12 = n4 == n3
    b13 = ~b12
    b14 = b11 | b13
    b15 = b10 & b14
    return b15
