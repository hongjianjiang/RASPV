# A test program of RASPV (VariantsSuite): a small Transformer Program with positions.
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
    weights = read_weights("small_weights.csv")
    positions = range(len(tokens))
    ones = [1] * len(tokens)

    def other_bracket(query, key):
        return key == ")" if query == "(" else key == "("

    nearest_other = select_closest(tokens, tokens, other_bracket)
    other_at = aggregate(nearest_other, positions)

    def opening(query, key):
        return key == "<s>" if query == "<s>" else key == "("

    nearest_opening = select_closest(tokens, tokens, opening)
    opening_at = aggregate(nearest_opening, positions)

    def by_position(position, key):
        return key == "<s>" if position in {0, 2, 5} else key == ")"

    counted = select(tokens, positions, by_position)
    first_count = aggregate_sum(counted, ones)

    def looked_at(query, position):
        return position == 1 if query == "(" else position == 0

    summed = select(other_at, tokens, looked_at)
    second_count = aggregate_sum(summed, first_count)

    def combine(second, first):
        return 1 if (second, first) in {(1, 1), (2, 1), (3, 2), (5, 0)} else 0

    combined = [combine(x, y) for x, y in zip(second_count, first_count)]
    return choose_labels(
        weights,
        by_value(weights, "tokens", tokens),
        by_value(weights, "positions", positions),
        by_value(weights, "other_at", other_at),
        by_value(weights, "opening_at", opening_at),
        by_value(weights, "combined", combined),
        by_size(weights, "ones", ones),
        by_size(weights, "first_count", first_count),
        by_size(weights, "second_count", second_count),
    )
