alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = b1 & is_b
    n1 = cumsum(b2)
    is_a = x == 0
    b3 = shift_right(is_a, 1, default=0)
    b4 = b3 & is_a
    n2 = cumsum(b4)
    b5 = n1 == n2
    b6 = ~b5
    b7 = has_seen(b4, full(x, 1))
    b8 = is_b & b7
    n3 = cumsum(b8)
    b9 = n3 <= 1
    b10 = b6 & b9
    b11 = ~b3
    b12 = is_a | b11
    is_c = x == 2
    n4 = cumsum(is_c)
    b13 = n4 == 1
    b14 = ~b13
    b15 = b12 | b14
    b16 = b10 & b15
    n5 = cumsum(is_b)
    b17 = n5 <= 2
    b18 = b11 | is_b
    b19 = b17 | b18
    b20 = b16 & b19
    return b20
