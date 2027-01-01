alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_d = x == 3
    is_c = x == 2
    is_b = x == 1
    is_a = x == 0
    b1 = has_seen(is_a, full(x, 1))
    b2 = is_b & b1
    b3 = has_seen(b2, full(x, 1))
    b4 = is_c & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = is_d & b5
    b7 = has_seen(b6, full(x, 1))
    return b7
