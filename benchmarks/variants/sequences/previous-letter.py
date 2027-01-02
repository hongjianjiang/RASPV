# RASP-L. The letter before this one, 1 for a and 2 for b, or 0 at the first position.
alphabet = {"a": 1, "b": 2}


def accept(x):
    return shift_right(x, 1)
