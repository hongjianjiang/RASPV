alphabet = {"a": 0}


def accept(x):
    b1 = indices(x) % 2 == 0
    is_a = x == 0
    b2 = shift_right(is_a, 1, default=0)
    b3 = shift_right(b2, 1, default=0)
    n1 = cumsum(b3)
    b4 = indices(x) % 2 == 1
    b5 = indices(x) == 0
    b6 = b4 | b5
    b7 = shift_right(b6, 1, default=0)
    n2 = cumsum(b7)
    b8 = n1 == n2
    b9 = ~b8
    b10 = b1 & b9
    b11 = shift_right(b10, 1, default=0)
    b12 = b1 & b2
    b13 = shift_right(b12, 1, default=0)
    n3 = cumsum(b13)
    b14 = n3 == 3
    b15 = shift_right(b14, 1, default=0)
    b16 = ~b15
    b17 = b11 & b16
    return b17
