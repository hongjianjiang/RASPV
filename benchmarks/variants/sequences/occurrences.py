# RASP-L. How often the letter at this position has occurred so far: a number without a bound.
alphabet = {"a": 0, "b": 1}


def accept(x):
    return num_prev(x, x)
