alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    b1 = indices(x) == 0
    b2 = is_a & b1
    b3 = has_seen(b2, full(x, 1))
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    b4 = n1 == n2
    b5 = b3 & b4
    n3 = num_prev(x, x)
    b6 = shift_right(is_b, 1, default=0)
    n4 = cumsum(b6)
    b7 = n3 <= n4
    b8 = has_seen(b7, full(x, 1))
    b9 = ~b8
    b10 = b5 & b9
    b11 = indices(x) % 2 == 0
    n5 = cumsum(b11)
    b12 = shift_right(is_a, 1, default=0)
    b13 = shift_right(b12, 1, default=0)
    n6 = cumsum(b13)
    b14 = n5 + 1 == n6
    b15 = has_seen(b14, full(x, 1))
    b16 = ~b15
    b17 = b10 & b16
    return b17
