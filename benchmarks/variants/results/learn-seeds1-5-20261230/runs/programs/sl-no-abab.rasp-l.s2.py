alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = ~b1
    b3 = is_a & b2
    b4 = shift_right(b3, 1, default=0)
    b5 = is_b & b4
    n1 = cumsum(b5)
    b6 = n1 <= 1
    n2 = cumsum(is_a)
    n3 = cumsum(is_b)
    b7 = n2 + 1 <= n3
    b8 = shift_right(b1, 1, default=0)
    b9 = is_a | b8
    b10 = b7 | b9
    b11 = b6 & b10
    b12 = shift_right(is_b, 1, default=0)
    b13 = shift_right(b12, 1, default=0)
    b14 = is_a | b13
    n4 = cumsum(b14)
    b15 = b2 | is_a
    n5 = cumsum(b15)
    b16 = n4 <= n5
    b17 = b11 & b16
    b18 = is_a | b1
    b19 = shift_right(b18, 1, default=0)
    b20 = indices(x) % 2 == 1
    b21 = b20 | is_b
    b22 = b19 | b21
    b23 = b17 & b22
    return b23
