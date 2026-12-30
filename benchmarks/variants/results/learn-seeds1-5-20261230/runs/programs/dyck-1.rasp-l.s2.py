alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    b1 = n1 == n2
    n3 = num_prev(x, x)
    b2 = n1 + 1 <= n3
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    b5 = b1 & b4
    return b5
