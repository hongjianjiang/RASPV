alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = is_a & b1
    n1 = cumsum(b2)
    is_b = x == 1
    b3 = shift_right(is_b, 1, default=0)
    b4 = b3 & is_b
    n2 = cumsum(b4)
    b5 = n1 == n2
    b6 = ~b5
    b7 = has_seen(b2, full(x, 1))
    b8 = is_b & b7
    n3 = cumsum(b8)
    b9 = n3 <= 1
    b10 = b6 & b9
    n4 = cumsum(is_b)
    n5 = num_prev(x, x)
    b11 = n4 <= n5
    b12 = ~b1
    b13 = b11 | b12
    b14 = b10 & b13
    is_c = x == 2
    n6 = cumsum(is_c)
    b15 = n6 == 1
    b16 = ~b15
    b17 = b12 | is_a
    b18 = b16 | b17
    b19 = b14 & b18
    return b19
