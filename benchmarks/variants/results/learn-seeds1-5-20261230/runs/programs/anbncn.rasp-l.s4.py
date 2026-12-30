alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    n1 = num_prev(x, x)
    is_b = x == 1
    n2 = cumsum(is_b)
    b1 = n1 == n2
    is_c = x == 2
    b2 = shift_right(is_c, 1, default=0)
    b3 = is_b & b2
    b4 = has_seen(b3, full(x, 1))
    b5 = ~b4
    b6 = b1 & b5
    n3 = cumsum(is_c)
    b7 = indices(x) == 0
    is_a = x == 0
    b8 = b7 | is_a
    n4 = cumsum(b8)
    b9 = n3 == n4
    b10 = b6 & b9
    return b10
