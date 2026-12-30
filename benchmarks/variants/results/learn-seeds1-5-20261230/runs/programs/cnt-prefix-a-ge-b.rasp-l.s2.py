alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    n2 = num_prev(x, x)
    b1 = n1 + 1 <= n2
    b2 = has_seen(b1, full(x, 1))
    b3 = ~b2
    return b3
