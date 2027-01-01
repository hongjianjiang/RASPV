alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    n1 = cumsum(b1)
    is_a = x == 0
    b2 = b1 & is_a
    n2 = cumsum(b2)
    b3 = n1 == n2
    return b3
