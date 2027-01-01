alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = b1 & is_a
    n1 = cumsum(b2)
    b3 = n1 <= 3
    return b3
