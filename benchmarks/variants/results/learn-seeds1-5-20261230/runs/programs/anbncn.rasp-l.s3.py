alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    is_c = x == 2
    b1 = shift_right(is_c, 1, default=0)
    b2 = is_b & b1
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    n1 = cumsum(is_b)
    n2 = cumsum(is_c)
    b5 = n1 == n2
    b6 = b4 & b5
    n3 = num_prev(x, x)
    is_a = x == 0
    b7 = shift_right(is_a, 1, default=0)
    b8 = shift_right(b7, 1, default=0)
    n4 = cumsum(b8)
    b9 = n3 == n4
    b10 = b6 & b9
    return b10
