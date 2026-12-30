alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    b1 = shift_right(is_b, 1, default=0)
    b2 = has_seen(b1, full(x, 1))
    is_a = x == 0
    n1 = cumsum(is_a)
    b3 = indices(x) % 2 == 1
    b4 = b3 | is_b
    n2 = cumsum(b4)
    b5 = n1 == n2
    b6 = b2 & b5
    return b6
