alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = is_b & b1
    n1 = cumsum(b2)
    b3 = n1 <= 2
    b4 = shift_right(b2, 1, default=0)
    b5 = is_a & b4
    b6 = has_seen(b5, full(x, 1))
    b7 = ~b6
    b8 = is_a | b7
    b9 = b3 & b8
    n2 = num_prev(x, x)
    n3 = cumsum(is_a)
    b10 = n2 + 1 == n3
    n4 = cumsum(b10)
    b11 = n4 <= 1
    b12 = b9 & b11
    return b12
