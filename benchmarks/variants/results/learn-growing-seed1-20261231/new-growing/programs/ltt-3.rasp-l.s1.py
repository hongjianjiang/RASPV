alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    is_b = x == 1
    b2 = b1 & is_b
    b3 = shift_right(b2, 1, default=0)
    b4 = b3 & is_b
    b5 = shift_right(b4, 1, default=0)
    b6 = b5 & is_a
    n1 = cumsum(b6)
    b7 = n1 <= 1
    b8 = ~b7
    b9 = shift_right(is_b, 1, default=0)
    b10 = b9 & is_b
    b11 = shift_right(b10, 1, default=0)
    n2 = cumsum(b11)
    b12 = n2 <= 3
    b13 = ~b12
    b14 = b8 & b13
    b15 = shift_right(b9, 1, default=0)
    b16 = is_a & b15
    n3 = cumsum(b16)
    b17 = n3 == 3
    b18 = ~b17
    b19 = b14 & b18
    b20 = indices(x) % 2 == 0
    b21 = b9 & b20
    n4 = cumsum(b21)
    b22 = n4 == 3
    b23 = ~b22
    b24 = b19 & b23
    return b24
