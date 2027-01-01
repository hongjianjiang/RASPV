alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    b1 = indices(x) % 2 == 1
    is_a = x == 0
    b2 = b1 | is_a
    n1 = cumsum(b2)
    is_b = x == 1
    b3 = shift_right(is_b, 1, default=0)
    b4 = is_b | b3
    n2 = cumsum(b4)
    b5 = n1 <= n2
    is_c = x == 2
    b6 = shift_right(is_c, 1, default=0)
    b7 = shift_right(b6, 1, default=0)
    b8 = is_a & b7
    n3 = cumsum(b8)
    b9 = n3 <= 1
    b10 = is_b | b9
    b11 = b5 & b10
    n4 = cumsum(is_a)
    n5 = cumsum(is_b)
    b12 = n4 <= n5
    b13 = is_b | b12
    b14 = b11 & b13
    b15 = ~is_a
    b16 = b15 | b1
    b17 = shift_right(is_a, 1, default=0)
    b18 = ~b17
    b19 = b16 | b18
    b20 = b14 & b19
    return b20
