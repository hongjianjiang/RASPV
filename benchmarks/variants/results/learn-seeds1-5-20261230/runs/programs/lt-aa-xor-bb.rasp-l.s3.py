alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = is_b & b1
    n1 = cumsum(b2)
    is_a = x == 0
    b3 = shift_right(is_a, 1, default=0)
    b4 = b3 & is_a
    n2 = cumsum(b4)
    b5 = n1 == n2
    b6 = ~b5
    b7 = has_seen(b4, full(x, 1))
    b8 = b1 & b7
    n3 = cumsum(b8)
    b9 = n3 <= 1
    b10 = b6 & b9
    b11 = shift_right(b1, 1, default=0)
    b12 = is_a & b11
    n4 = cumsum(b12)
    b13 = n4 <= 2
    b14 = b10 & b13
    b15 = ~b3
    is_c = x == 2
    n5 = cumsum(is_c)
    n6 = num_prev(x, x)
    b16 = n5 <= n6
    b17 = b15 | b16
    b18 = b14 & b17
    return b18
