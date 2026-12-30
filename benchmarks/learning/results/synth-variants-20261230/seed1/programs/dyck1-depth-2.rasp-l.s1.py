alphabet = {"a": 0, "b": 1}


def accept(x):
    n1 = num_prev(x, x)
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    n2 = cumsum(b1)
    b2 = n1 == n2
    b3 = indices(x) % 2 == 1
    b4 = b1 & is_a
    b5 = shift_right(b4, 1, default=0)
    b6 = b3 & b5
    b7 = has_seen(b6, full(x, 1))
    b8 = ~b7
    b9 = b2 & b8
    return b9
