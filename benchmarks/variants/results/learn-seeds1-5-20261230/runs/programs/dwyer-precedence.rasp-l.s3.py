alphabet = {"n": 0, "p": 1, "q": 2}


def accept(x):
    is_p = x == 1
    b1 = shift_right(is_p, 1, default=0)
    is_q = x == 2
    b2 = b1 | is_q
    b3 = has_seen(b2, full(x, 1))
    b4 = ~b3
    b5 = is_p & b4
    b6 = has_seen(b5, full(x, 1))
    b7 = ~b6
    return b7
