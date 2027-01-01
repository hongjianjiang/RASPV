alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_d = x == 3
    is_a = x == 0
    b1 = has_seen(is_a, full(x, 1))
    b2 = is_d & b1
    n1 = cumsum(b2)
    b3 = n1 <= 1
    b4 = ~b3
    return b4
