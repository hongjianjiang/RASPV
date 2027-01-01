alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = shift_right(b1, 1, default=0)
    b3 = is_a & b2
    n1 = cumsum(b3)
    b4 = n1 <= 3
    b5 = ~b4
    b6 = is_b & b1
    n2 = cumsum(b6)
    b7 = n2 <= 3
    b8 = ~b7
    b9 = b5 & b8
    b10 = b1 & is_a
    n3 = cumsum(b10)
    b11 = n3 <= 3
    b12 = ~b11
    b13 = b9 & b12
    b14 = shift_right(is_a, 1, default=0)
    b15 = shift_right(b14, 1, default=0)
    b16 = is_a & b15
    n4 = cumsum(b16)
    b17 = n4 <= 3
    b18 = b13 & b17
    return b18
