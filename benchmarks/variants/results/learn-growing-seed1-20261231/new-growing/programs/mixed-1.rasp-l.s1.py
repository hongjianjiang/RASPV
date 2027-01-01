alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    b1 = has_seen(is_a, full(x, 1))
    is_b = x == 1
    b2 = indices(x) == 0
    b3 = shift_right(b2, 1, default=0)
    b4 = is_b & b3
    b5 = has_seen(b4, full(x, 1))
    b6 = b1 & b5
    is_c = x == 2
    n1 = cumsum(is_c)
    n2 = indices(x) + 1
    b7 = n1 + 1 == n2
    b8 = is_c & b7
    b9 = has_seen(b8, full(x, 1))
    b10 = b6 & b9
    return b10
