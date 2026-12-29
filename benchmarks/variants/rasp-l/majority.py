# RASP-L for "more b than a": the mean of the doubled tokens is at least 1, and not exactly 1.
alphabet = {"a": 0, "b": 1}


def accept(x):
    at_least_half = kqv(x, x, 2 * x, lambda k, q: True, reduction="mean")
    return (at_least_half >= 1) & (num_prev(x, full(x, 0)) != num_prev(x, full(x, 1)))
