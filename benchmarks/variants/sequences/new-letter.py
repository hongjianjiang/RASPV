# RASP-L. 1 where a letter occurs for the first time, else 0.
alphabet = {"a": 0, "b": 1, "c": 2}


def accept(x):
    return num_prev(x, x) == 1
