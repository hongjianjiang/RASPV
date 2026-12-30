alphabet = {"a": 0}


def accept(x):
    b1 = indices(x) == 0
    is_a = x == 0
    b2 = shift_right(is_a, 1, default=0)
    b3 = indices(x) % 2 == 0
    b4 = b2 & b3
    b5 = shift_right(b4, 1, default=0)
    n1 = cumsum(b5)
    b6 = n1 == 3
    b7 = b1 | b6
    b8 = shift_right(b7, 1, default=0)
    b9 = ~b8
    b10 = indices(x) % 2 == 1
    n2 = cumsum(b10)
    b11 = n2 == 3
    b12 = ~b11
    b13 = b10 & b12
    b14 = b9 & b13
    return b14
