alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    b1 = n1 <= n2
    b2 = n2 <= n1 + n1
    b3 = b1 & b2
    return b3
