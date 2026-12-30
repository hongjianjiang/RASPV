alphabet = {"a": 0}


def accept(x):
    b1 = indices(x) % 2 == 0
    b2 = indices(x) == 0
    b3 = shift_right(b2, 1, default=0)
    n1 = cumsum(b3)
    is_a = x == 0
    b4 = shift_right(is_a, 1, default=0)
    b5 = b1 & b4
    b6 = shift_right(b5, 1, default=0)
    n2 = cumsum(b6)
    b7 = n1 == n2
    b8 = ~b7
    b9 = b1 & b8
    b10 = shift_right(b9, 1, default=0)
    b11 = n2 == 3
    b12 = shift_right(b11, 1, default=0)
    b13 = ~b12
    b14 = b10 & b13
    return b14
