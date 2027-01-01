alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = indices(x) % 2 == 1
    b3 = b1 & b2
    b4 = shift_right(b3, 1, default=0)
    n1 = cumsum(b4)
    b5 = n1 == 2
    b6 = is_b & b5
    b7 = has_seen(b6, full(x, 1))
    b8 = ~b7
    b9 = indices(x) == 0
    b10 = ~b9
    n2 = cumsum(b2)
    b11 = n2 == 3
    b12 = ~b11
    b13 = b10 & b12
    b14 = b8 & b13
    n3 = num_prev(x, x)
    b15 = n3 == 2
    b16 = shift_right(b15, 1, default=0)
    b17 = ~b16
    b18 = has_seen(is_a, full(x, 1))
    b19 = b17 & b18
    b20 = b14 & b19
    n4 = cumsum(is_a)
    b21 = n4 <= 3
    b22 = b2 | b1
    b23 = b21 | b22
    b24 = b20 & b23
    return b24
