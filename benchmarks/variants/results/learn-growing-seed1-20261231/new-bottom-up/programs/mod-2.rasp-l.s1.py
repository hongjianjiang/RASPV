alphabet = {"a": 0, "b": 1}


def accept(x):
    b1 = indices(x) % 2 == 1
    b2 = indices(x) % 2 == 0
    n1 = cumsum(b2)
    b3 = n1 == 2
    b4 = ~b3
    b5 = b1 & b4
    is_a = x == 0
    b6 = is_a & b1
    n2 = cumsum(b6)
    is_b = x == 1
    b7 = b1 & is_b
    n3 = cumsum(b7)
    b8 = n2 == n3
    b9 = ~b8
    b10 = b5 & b9
    b11 = b1 | is_b
    n4 = cumsum(b11)
    b12 = b1 | is_a
    n5 = cumsum(b12)
    b13 = n4 == n5
    b14 = ~b13
    b15 = b10 & b14
    b16 = shift_right(b11, 1, default=0)
    n6 = cumsum(b16)
    b17 = n5 + 1 == n6
    b18 = ~b17
    b19 = b15 & b18
    return b19
