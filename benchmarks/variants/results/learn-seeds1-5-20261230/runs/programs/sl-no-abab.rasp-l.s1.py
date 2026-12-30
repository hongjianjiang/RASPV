alphabet = {"a": 0, "b": 1}


def accept(x):
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    is_b = x == 1
    b2 = b1 & is_b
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
    b13 = indices(x) % 2 == 1
    b14 = shift_right(is_b, 1, default=0)
    b15 = is_a & b14
    n5 = cumsum(b15)
    b16 = n5 <= 2
    b17 = b13 | b16
    b18 = b12 & b17
    return b18
