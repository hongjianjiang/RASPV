alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    is_b = x == 1
    b1 = shift_right(is_a, 1, default=0)
    b2 = is_b & b1
    b3 = shift_right(b2, 1, default=0)
    b4 = is_a & b3
    n1 = cumsum(b4)
    b5 = n1 <= 1
    b6 = ~b5
    return b6
