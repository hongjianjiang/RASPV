alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_d = x == 3
    is_b = x == 1
    b1 = has_seen(is_b, full(x, 1))
    b2 = is_d & b1
    b3 = has_seen(b2, full(x, 1))
    is_c = x == 2
    b4 = is_c & b1
    b5 = has_seen(b4, full(x, 1))
    b6 = ~b5
    b7 = b3 & b6
    return b7
