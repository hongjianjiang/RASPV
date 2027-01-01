alphabet = {"a": 0, "b": 1, "c": 2, "d": 3}


def accept(x):
    is_d = x == 3
    b1 = shift_right(is_d, 1, default=0)
    is_c = x == 2
    b2 = shift_right(is_c, 1, default=0)
    b3 = has_seen(b2, full(x, 1))
    b4 = b1 & b3
    n1 = cumsum(b4)
    b5 = n1 <= 1
    is_a = x == 0
    b6 = is_a & b1
    b7 = shift_right(b6, 1, default=0)
    n2 = cumsum(is_a)
    b8 = n2 == 1
    b9 = b7 & b8
    b10 = b5 | b9
    b11 = b1 & is_d
    b12 = shift_right(b11, 1, default=0)
    b13 = b12 & is_c
    b14 = shift_right(b13, 1, default=0)
    b15 = b14 & is_a
    b16 = b10 | b15
    b17 = b1 & is_a
    b18 = shift_right(b17, 1, default=0)
    b19 = b18 & is_c
    b20 = shift_right(b19, 1, default=0)
    b21 = b20 & is_a
    b22 = b16 | b21
    b23 = indices(x) % 2 == 1
    b24 = is_a | b23
    is_b = x == 1
    b25 = shift_right(is_b, 1, default=0)
    b26 = is_d | b25
    b27 = b24 & b26
    b28 = has_seen(b27, full(x, 1))
    b29 = ~b28
    b30 = b22 | b29
    b31 = shift_right(b2, 1, default=0)
    b32 = has_seen(b31, full(x, 1))
    b33 = is_d & b32
    b34 = has_seen(b33, full(x, 1))
    b35 = is_b & b34
    b36 = has_seen(b35, full(x, 1))
    b37 = ~b36
    b38 = b30 | b37
    b39 = shift_right(is_a, 1, default=0)
    b40 = ~is_a
    b41 = b39 | b40
    b42 = shift_right(b41, 1, default=0)
    b43 = is_d & b42
    b44 = has_seen(b43, full(x, 1))
    b45 = is_b & b44
    b46 = has_seen(b45, full(x, 1))
    b47 = ~b46
    b48 = b38 | b47
    b49 = has_seen(is_c, full(x, 1))
    b50 = b1 & b49
    b51 = has_seen(b50, full(x, 1))
    b52 = is_d & b51
    b53 = has_seen(b52, full(x, 1))
    b54 = is_b & b53
    b55 = has_seen(b54, full(x, 1))
    b56 = ~b55
    b57 = b48 | b56
    return b57
