# A test program of RASPV (VariantsSuite): a Transformer Program without positions.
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
    weights = read_weights("dyck-1.table_weights.csv")
    ones = [1] * len(tokens)

    def is_a(query, key):
        return key == "a"

    as_so_far = select(tokens, tokens, is_a)
    a_count = aggregate_sum(as_so_far, ones)

    def is_b(query, key):
        return key == "b"

    bs_so_far = select(tokens, tokens, is_b)
    b_count = aggregate_sum(bs_so_far, ones)

    def below(opened, closed):
        return 1 if opened < closed else 0

    negative = [below(x, y) for x, y in zip(a_count, b_count)]

    def holds(query, key):
        return key == 1

    negatives_so_far = select(negative, tokens, holds)
    negative_count = aggregate_sum(negatives_so_far, ones)
    return choose_labels(
        weights,
        by_value(weights, "tokens", tokens),
        by_size(weights, "ones", ones),
        by_size(weights, "a_count", a_count),
        by_size(weights, "b_count", b_count),
        by_size(weights, "negative_count", negative_count),
    )
