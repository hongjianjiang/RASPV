# RASP-L for (ab)+ up to renaming: starts with b, ends with a, never repeats a letter.
alphabet = {"a": 0, "b": 1}


def accept(x):
    prev = shift_right(x, 1, default=0)
    repeat = has_seen(x == prev, full(x, 1))
    return (x == 0) & ~repeat
