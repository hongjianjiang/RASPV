alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    b1 = indices(x) == 0
    b2 = ~b1
    b3 = shift_right(b2, 1, default=0)
    n1 = num_prev(x, x)
    is_b = x == 1
    n2 = cumsum(is_b)
    b4 = n1 == n2
    b5 = b3 & b4
    return b5
