alphabet = {"a": 0, "b": 1}


def accept(x):
    n1 = num_prev(x, x)
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    n2 = cumsum(b1)
    b2 = n1 == n2
    n3 = cumsum(is_a)
    is_b = x == 1
    b3 = shift_right(is_b, 1, default=0)
    n4 = cumsum(b3)
    b4 = n3 == n4
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = b2 & b6
    return b7
