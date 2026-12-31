# Written by hand for VariantsSuite: a program without positions.
import numpy as np
import pandas as pd


def select_closest(keys, queries, predicate):
    scores = [[False for _ in keys] for _ in queries]
    for i, q in enumerate(queries):
        matches = [j for j, k in enumerate(keys[: i + 1]) if predicate(q, k)]
        if not (any(matches)):
            scores[i][0] = True
        else:
            j = min(matches, key=lambda j: len(matches) if j == i else abs(i - j))
            scores[i][j] = True
    return scores


def select(keys, queries, predicate):
    return [[predicate(q, k) for k in keys[: i + 1]] for i, q in enumerate(queries)]


def aggregate(attention, values):
    return [[v for a, v in zip(attn, values) if a][0] for attn in attention]


def aggregate_sum(attention, values):
    return [sum([v for a, v in zip(attn, values) if a]) for attn in attention]


def run(tokens):
    classifier_weights = pd.read_csv(
        "dyck-1.table_weights.csv",
        index_col=[0, 1],
        dtype={"feature": str},
    )
    token_scores = classifier_weights.loc[[("tokens", str(v)) for v in tokens]]
    ones = [1 for _ in range(len(tokens))]
    one_scores = classifier_weights.loc[[("ones", "_") for v in ones]].mul(ones, axis=0)
    def num_predicate_0_0(q_token, k_token):
        if q_token in {"a", "b", "<s>"}:
            return k_token == "a"
    num_attn_0_0_pattern = select(tokens, tokens, num_predicate_0_0)
    num_attn_0_0_outputs = aggregate_sum(num_attn_0_0_pattern, ones)
    def num_predicate_0_1(q_token, k_token):
        if q_token in {"a", "b", "<s>"}:
            return k_token == "b"
    num_attn_0_1_pattern = select(tokens, tokens, num_predicate_0_1)
    num_attn_0_1_outputs = aggregate_sum(num_attn_0_1_pattern, ones)
    def num_mlp_0_0(x, y):
        return 1 if x < y else 0
    num_mlp_0_0_outputs = [num_mlp_0_0(k0, k1) for k0, k1 in zip(num_attn_0_0_outputs, num_attn_0_1_outputs)]
    def num_predicate_1_0(q_token, k):
        if q_token in {"a", "b", "<s>"}:
            return k == 1
    num_attn_1_0_pattern = select(num_mlp_0_0_outputs, tokens, num_predicate_1_0)
    num_attn_1_0_outputs = aggregate_sum(num_attn_1_0_pattern, ones)
    num_attn_0_0_output_scores = classifier_weights.loc[[("num_attn_0_0_outputs", "_") for v in num_attn_0_0_outputs]].mul(num_attn_0_0_outputs, axis=0)
    num_attn_0_1_output_scores = classifier_weights.loc[[("num_attn_0_1_outputs", "_") for v in num_attn_0_1_outputs]].mul(num_attn_0_1_outputs, axis=0)
    num_attn_1_0_output_scores = classifier_weights.loc[[("num_attn_1_0_outputs", "_") for v in num_attn_1_0_outputs]].mul(num_attn_1_0_outputs, axis=0)
    feature_logits = pd.concat([df.reset_index() for df in [token_scores, one_scores, num_attn_0_0_output_scores, num_attn_0_1_output_scores, num_attn_1_0_output_scores]])
    logits = feature_logits.groupby(level=0).sum(numeric_only=True).to_numpy()
    classes = classifier_weights.columns.to_numpy()
    predictions = classes[logits.argmax(-1)]
    if tokens[0] == "<s>":
        predictions[0] = "<s>"
    return predictions.tolist()
