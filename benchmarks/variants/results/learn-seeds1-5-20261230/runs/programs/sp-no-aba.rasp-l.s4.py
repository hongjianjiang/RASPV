alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = ~b1
    b3 = is_a & b2
    n1 = cumsum(b3)
    b4 = n1 <= 1
    return b4
