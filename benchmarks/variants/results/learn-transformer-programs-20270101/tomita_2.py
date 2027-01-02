# A Transformer Program learned by RASPV. It accepts a word if its last letter gets the label T.
# Helper functions of RASPV for Transformer Programs.
import csv
from fractions import Fraction


def closest_position(here, query, keys, test):
    # Walk back from here. Our own position, if it passes, counts as being as far away as keys pass in total.
    own = test(query, keys[here])
    total = sum(1 for key in keys[:here + 1] if test(query, key))
    for step in range(1, here + 1):
        if test(query, keys[here - step]):
            return here - step
        if own and step >= total:
            return here
    return here if own else 0


def select_closest(keys, queries, test):
    return [closest_position(here, query, keys, test) for here, query in enumerate(queries)]


def select(keys, queries, test):
    return [[at for at in range(here + 1) if test(query, keys[at])] for here, query in enumerate(queries)]


def aggregate(chosen, values):
    return [values[at] for at in chosen]


def aggregate_sum(chosen, numbers):
    return [sum(numbers[at] for at in several) for several in chosen]


def read_weights(name):
    # The labels, and the scores of every value of every variable.
    with open(name, newline="") as file:
        header, *lines = csv.reader(file)
    return header[2:], {(line[0], line[1]): [Fraction(cell) for cell in line[2:]] for line in lines}


def by_value(weights, variable, values):
    return [weights[1][variable, str(value)] for value in values]


def by_size(weights, variable, numbers):
    return [[number * score for score in weights[1][variable, "_"]] for number in numbers]


def choose_labels(weights, *scores):
    # The label with the largest sum at each position, the first one of several.
    labels = []
    for rows in zip(*scores):
        sums = [sum(column) for column in zip(*rows)]
        labels.append(weights[0][sums.index(max(sums))])
    return labels


def run(tokens):
    weights = read_weights("tomita_2_weights.csv")
    ones = [1] * len(tokens)
    def match_1(query, key):
        return True
    head_1 = select_closest(tokens, tokens, match_1)
    seen_1 = aggregate(head_1, tokens)
    def rule_1(x):
        return 1 if x in {"<s>", "a"} else 0
    table_1 = [rule_1(x) for x in seen_1]
    def rule_2(x, y):
        if x in {0}:
            return 0
        return 1 if y in {"a", "b"} else 0
    table_2 = [rule_2(x, y) for x, y in zip(table_1, tokens)]
    seen_2 = aggregate(head_1, table_2)
    def rule_3(x, y):
        if x in {"b"}:
            return 1 if y in {1} else 0
        return 0
    table_3 = [rule_3(x, y) for x, y in zip(tokens, seen_2)]
    def match_2(query, key):
        return key in {1}
    several_1 = select(table_3, tokens, match_2)
    count_1 = aggregate_sum(several_1, ones)
    def rule_4(x):
        return 1 if x < 1 else 0
    table_4 = [rule_4(x) for x in count_1]
    return choose_labels(weights, by_value(weights, "tokens", tokens), by_value(weights, "seen_1", seen_1), by_value(weights, "table_4", table_4))


if __name__ == "__main__":
    import os
    import sys
    os.chdir(os.path.dirname(os.path.abspath(__file__)))
    for argument in sys.argv[1:]:
        print(argument, run(["<s>", *argument])[-1])
