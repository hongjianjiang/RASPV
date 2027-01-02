# RASP-L. The number of a minus the number of b so far, which may be negative.
alphabet = {"a": 0, "b": 1}


def accept(x):
    return cumsum(x == 0) - cumsum(x == 1)
