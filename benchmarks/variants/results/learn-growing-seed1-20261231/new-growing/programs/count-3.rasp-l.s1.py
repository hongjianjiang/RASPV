alphabet = {"a": 0, "b": 1}


def accept(x):
    b1 = indices(x) == 0
    is_a = x == 0
    n1 = cumsum(is_a)
    is_b = x == 1
    n2 = cumsum(is_b)
    b2 = n1 + n1 <= n2
    b3 = ~b2
    b4 = b1 | b3
    b5 = n1 + 5 <= n2
    b6 = ~b5
    b7 = b4 & b6
    b8 = indices(x) % 2 == 0
    n3 = num_prev(x, x)
    b9 = shift_right(is_a, 1, default=0)
    b10 = b9 | is_a
    n4 = cumsum(b10)
    b11 = n3 <= n4
    b12 = b8 | b11
    b13 = b7 & b12
    b14 = shift_right(is_b, 1, default=0)
    n5 = cumsum(b14)
    b15 = b8 | is_a
    n6 = cumsum(b15)
    b16 = n5 <= n6
    b17 = is_a | b16
    b18 = b13 & b17
    return b18
