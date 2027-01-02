# RASP-L. The number of letters so far modulo 3.
alphabet = {"a": 0, "b": 1}


def accept(x):
    return (indices(x) % 3 + 1) % 3
