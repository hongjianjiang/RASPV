alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    is_c = x == 2
    b2 = shift_right(is_c, 1, default=0)
    b3 = has_seen(b2, full(x, 1))
    b4 = b1 & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    is_b = x == 1
    n1 = cumsum(is_c)
    n2 = cumsum(is_a)
    b7 = n1 == n2
    b8 = ~b7
    b9 = is_b & b8
    b10 = has_seen(b9, full(x, 1))
    b11 = b6 & b10
    b12 = shift_right(b1, 1, default=0)
    b13 = is_c & b12
    b14 = has_seen(b13, full(x, 1))
    b15 = is_b & b14
    b16 = has_seen(b15, full(x, 1))
    b17 = ~b16
    b18 = b11 & b17
    b19 = has_seen(is_a, full(x, 1))
    b20 = is_c & b19
    n3 = cumsum(b20)
    b21 = n3 <= 1
    b22 = b18 & b21
    return b22
