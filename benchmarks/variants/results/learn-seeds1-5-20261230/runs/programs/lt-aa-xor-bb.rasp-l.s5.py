alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = is_a & b1
    n1 = cumsum(b2)
    is_b = x == 1
    b3 = shift_right(is_b, 1, default=0)
    b4 = is_b & b3
    n2 = cumsum(b4)
    b5 = n1 == n2
    b6 = ~b5
    b7 = has_seen(b2, full(x, 1))
    b8 = is_b & b7
    n3 = cumsum(b8)
    b9 = n3 <= 1
    b10 = b6 & b9
    n4 = cumsum(is_b)
    b11 = n4 <= 2
    b12 = ~b1
    b13 = is_b | b12
    b14 = b11 | b13
    b15 = b10 & b14
    b16 = ~is_b
    b17 = indices(x) % 2 == 1
    b18 = b17 & is_a
    n5 = cumsum(b18)
    b19 = n5 <= 1
    b20 = b16 | b19
    b21 = b15 & b20
    return b21
