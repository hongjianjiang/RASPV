# RASP-L for "as many a as b".
alphabet = {"a": 0, "b": 1}


def accept(x):
    return num_prev(x, full(x, 0)) == num_prev(x, full(x, 1))
