package raspv.variants

/** The Python functions that our own Transformer Programs bring along, so that such a file runs by itself. They are
  * written for RASPV from the meaning of the operations. select_closest gives for each query the position it reads, and
  * select the list of these positions; aggregate and aggregate_sum read the values there. */
object Helpers:
  private val head = """# Helper functions of RASPV for Transformer Programs.
    |import csv
    |from fractions import Fraction
    |
    |
    |""".stripMargin

  private val closestSoFar = """def closest_position(here, query, keys, test):
    |    # Walk back from here. Our own position, if it passes, counts as being as far away as keys pass in total.
    |    own = test(query, keys[here])
    |    total = sum(1 for key in keys[:here + 1] if test(query, key))
    |    for step in range(1, here + 1):
    |        if test(query, keys[here - step]):
    |            return here - step
    |        if own and step >= total:
    |            return here
    |    return here if own else 0
    |
    |
    |""".stripMargin

  private val closestAnywhere = """def closest_position(here, query, keys, test):
    |    # Walk away from here in both directions, left first. Our own position, if it passes, counts as being as far
    |    # away as keys pass in total.
    |    own = test(query, keys[here])
    |    total = sum(1 for key in keys if test(query, key))
    |    for step in range(1, len(keys)):
    |        if step <= here and test(query, keys[here - step]):
    |            return here - step
    |        if own and step >= total:
    |            return here
    |        if here + step < len(keys) and test(query, keys[here + step]):
    |            return here + step
    |    return here if own else 0
    |
    |
    |""".stripMargin

  private def select(last: String) = s"""def select_closest(keys, queries, test):
    |    return [closest_position(here, query, keys, test) for here, query in enumerate(queries)]
    |
    |
    |def select(keys, queries, test):
    |    return [[at for at in range($last) if test(query, keys[at])] for here, query in enumerate(queries)]
    |
    |
    |""".stripMargin

  private val rest = """def aggregate(chosen, values):
    |    return [values[at] for at in chosen]
    |
    |
    |def aggregate_sum(chosen, numbers):
    |    return [sum(numbers[at] for at in several) for several in chosen]
    |
    |
    |def read_weights(name):
    |    # The labels, and the scores of every value of every variable.
    |    with open(name, newline="") as file:
    |        header, *lines = csv.reader(file)
    |    return header[2:], {(line[0], line[1]): [Fraction(cell) for cell in line[2:]] for line in lines}
    |
    |
    |def by_value(weights, variable, values):
    |    return [weights[1][variable, str(value)] for value in values]
    |
    |
    |def by_size(weights, variable, numbers):
    |    return [[number * score for score in weights[1][variable, "_"]] for number in numbers]
    |
    |
    |def choose_labels(weights, *scores):
    |    # The label with the largest sum at each position, the first one of several.
    |    labels = []
    |    for rows in zip(*scores):
    |        sums = [sum(column) for column in zip(*rows)]
    |        labels.append(weights[0][sums.index(max(sums))])
    |    return labels
    |""".stripMargin

  /** Every position sees itself and the earlier ones. */
  val causal: String = head + closestSoFar + select("here + 1") + rest
  /** Every position sees all positions. */
  val ahead: String = head + closestAnywhere + select("len(keys)") + rest
