alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    is_a = x == 0
    b1 = indices(x) == 0
    is_c = x == 2
    b2 = b1 & is_c
    b3 = shift_right(b2, 1, default=0)
    b4 = is_a & b3
    b5 = has_seen(b4, full(x, 1))
    is_b = x == 1
    b6 = indices(x) % 2 == 1
    n1 = cumsum(b6)
    b7 = n1 <= 1
    b8 = is_b & b7
    b9 = has_seen(b8, full(x, 1))
    b10 = b5 & b9
    b11 = shift_right(is_a, 1, default=0)
    b12 = b11 & is_c
    b13 = shift_right(b12, 1, default=0)
    b14 = is_c & b13
    b15 = has_seen(b14, full(x, 1))
    b16 = ~b15
    b17 = b10 & b16
    return b17
