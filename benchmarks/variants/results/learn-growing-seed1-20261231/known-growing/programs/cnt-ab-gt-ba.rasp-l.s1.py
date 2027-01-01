alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    is_a = x == 0
    b2 = b1 & is_a
    n1 = cumsum(b2)
    b3 = shift_right(is_a, 1, default=0)
    b4 = b3 & is_b
    n2 = cumsum(b4)
    b5 = n1 + 1 <= n2
    return b5
