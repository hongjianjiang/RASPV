alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = is_b & b1
    n1 = cumsum(b2)
    b3 = n1 <= 1
    b4 = ~b3
    return b4
