alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_b = x == 1
    is_a = x == 0
    n1 = cumsum(is_a)
    b1 = n1 == 2
    b2 = is_b & b1
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    b5 = n1 <= 2
    b6 = ~b5
    b7 = is_b & b6
    b8 = has_seen(b7, full(x, 1))
    b9 = ~b8
    b10 = b4 & b9
    return b10
