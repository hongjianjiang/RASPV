alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = ~b1
    is_c = x == 2
    b3 = ~is_c
    b4 = b2 | b3
    return b4
