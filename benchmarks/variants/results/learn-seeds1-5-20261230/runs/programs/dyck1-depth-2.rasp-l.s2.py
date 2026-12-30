alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    b1 = n1 == n2
    b2 = indices(x) % 2 == 1
    b3 = shift_right(is_a, 1, default=0)
    b4 = ~b3
    b5 = is_b & b4
    b6 = shift_right(b5, 1, default=0)
    b7 = b2 & b6
    b8 = has_seen(b7, full(x, 1))
    b9 = ~b8
    b10 = b1 & b9
    return b10
