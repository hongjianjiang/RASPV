alphabet = {"a": 0, "b": 1}


def accept(x):
    b1 = indices(x) % 2 == 0
    n1 = cumsum(b1)
    is_a = x == 0
    b2 = shift_right(is_a, 1, default=0)
    is_b = x == 1
    b3 = b2 & is_b
    n2 = cumsum(b3)
    b4 = n1 == n2
    return b4
