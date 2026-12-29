# RASP-L for a^n b^n (n > 0): sorted (the maximum so far is the current token) and as many a as b.
alphabet = {"a": 0, "b": 1}


def accept(x):
    unsorted = maximum(x) != x
    seen = kqv(unsorted, full(x, 1), full(x, 1), equals, default=0, reduction="max")
    return (num_prev(x, full(x, 0)) == num_prev(x, full(x, 1))) & (seen == 0)
