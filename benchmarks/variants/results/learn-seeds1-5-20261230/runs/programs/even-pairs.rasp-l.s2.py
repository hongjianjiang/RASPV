alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    n1 = cumsum(b1)
    b2 = indices(x) == 0
    b3 = is_a | b2
    n2 = cumsum(b3)
    b4 = n1 + 1 == n2
    return b4
