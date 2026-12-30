alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    is_b = x == 1
    b2 = b1 & is_b
    n1 = cumsum(b2)
    b3 = shift_right(is_b, 1, default=0)
    b4 = b3 & is_a
    n2 = cumsum(b4)
    b5 = n1 <= n2
    b6 = ~b5
    return b6
