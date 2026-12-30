alphabet = {"a": 0, "b": 1}


def accept(x):
    is_b = x == 1
    is_a = x == 0
    b1 = shift_right(is_a, 1, default=0)
    b2 = ~b1
    b3 = b2 & is_a
    b4 = shift_right(b3, 1, default=0)
    b5 = is_b & b4
    n1 = cumsum(b5)
    b6 = n1 <= 1
    b7 = shift_right(b1, 1, default=0)
    b8 = is_a | b7
    n2 = cumsum(is_a)
    b9 = shift_right(is_b, 1, default=0)
    n3 = cumsum(b9)
    b10 = n2 <= n3
    b11 = b8 | b10
    b12 = b6 & b11
    b13 = shift_right(b9, 1, default=0)
    b14 = is_b & b13
    n4 = cumsum(b14)
    b15 = is_b & b2
    n5 = cumsum(b15)
    b16 = n4 <= n5
    b17 = b12 & b16
    b18 = indices(x) % 2 == 1
    b19 = b18 | b1
    n6 = num_prev(x, x)
    b20 = n2 <= n6
    b21 = b19 | b20
    b22 = b17 & b21
    return b22
