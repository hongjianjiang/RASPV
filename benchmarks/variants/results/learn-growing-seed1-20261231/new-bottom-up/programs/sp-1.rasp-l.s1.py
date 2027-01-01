alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    b1 = n1 <= 1
    is_c = x == 2
    n2 = cumsum(is_c)
    b2 = n2 <= 2
    b3 = b1 | b2
    b4 = ~is_c
    b5 = n1 == 1
    b6 = ~b5
    b7 = b4 | b6
    b8 = b3 & b7
    b9 = shift_right(is_c, 1, default=0)
    b10 = ~b9
    b11 = b10 | is_a
    b12 = shift_right(is_a, 1, default=0)
    b13 = ~b12
    b14 = shift_right(b13, 1, default=0)
    b15 = b11 | b14
    b16 = b8 & b15
    b17 = is_a & b9
    b18 = has_seen(b17, full(x, 1))
    b19 = is_c & b18
    n3 = cumsum(b19)
    b20 = n3 <= 1
    b21 = b16 & b20
    return b21
