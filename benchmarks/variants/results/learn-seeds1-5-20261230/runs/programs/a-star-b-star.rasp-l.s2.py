alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    n1 = cumsum(is_b)
    b1 = shift_right(is_b, 1, default=0)
    b2 = is_b | b1
    n2 = cumsum(b2)
    b3 = n1 == n2
    return b3
