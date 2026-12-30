alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    n1 = cumsum(b1)
    b2 = indices(x) == 0
    b3 = b2 | is_b
    n2 = cumsum(b3)
    b4 = n1 + 1 == n2
    return b4
