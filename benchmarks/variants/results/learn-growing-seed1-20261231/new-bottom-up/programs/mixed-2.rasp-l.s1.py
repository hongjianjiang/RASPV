alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_c = x == 2
    n1 = cumsum(is_c)
    b1 = n1 <= 1
    is_b = x == 1
    b2 = ~is_b
    b3 = b1 | b2
    b4 = n1 == 1
    b5 = ~b4
    b6 = b5 | b2
    b7 = b3 & b6
    is_a = x == 0
    b8 = shift_right(is_a, 1, default=0)
    b9 = ~b8
    b10 = b9 | is_b
    b11 = shift_right(b10, 1, default=0)
    b12 = indices(x) == 0
    b13 = b12 | b2
    b14 = b11 | b13
    b15 = b7 & b14
    return b15
