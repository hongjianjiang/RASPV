#!/usr/bin/env python3
"""Compile a RASP program with Tracr, for `raspv ... compile --backend tracr`.

    raspv_tracr.py compile JOB.json        used by raspv: compile, save the weights, run the transformer on words
    raspv_tracr.py run MODEL.npz WORD...   run saved weights (needs only NumPy); letters of a word are its
                                           characters, or its space-separated symbols
"""
import json
import sys
import time


def fail_without_tracr():
    try:
        import tracr.compiler.compiling  # noqa: F401
    except ImportError as e:
        print(f"cannot import Tracr: {e}", file=sys.stderr)
        sys.exit(3)


def compile_job(path):
    fail_without_tracr()
    import itertools
    import jax
    import jax.numpy as jnp
    import numpy as np
    from tracr.compiler import compiling

    with open(path) as f:
        job = json.load(f)
    scope = {}
    exec(compile(job["program"], "<rasp>", "exec"), scope)  # the program that raspv has just printed
    alphabet, n = scope["alphabet"], job["max_length"]
    bos = "BOS"
    while bos in alphabet:
        bos += "_"
    start = time.time()
    model = compiling.compile_rasp_to_model(
        scope["program"], vocab=set(alphabet), max_seq_len=n, causal=True, compiler_bos=bos,
        # Tracr reads a count c off 1/(c + 1).  The values for n - 1 and n differ by 1/(n(n + 1)), so the steps of
        # the feed-forward layer must be much narrower than that; with the default, 100, long words go wrong.
        mlp_exactness=100 * (n + 1) ** 2)
    seconds = time.time() - start
    c = model.model_config
    if job.get("out"):
        save(job["out"], model, scope, bos, n)

    words = job["words"]
    answers = [scope["accepts_empty_word"]] * len(words)
    forward = jax.jit(lambda p, x: model.forward(p, x).unembedded_output[:, -1])
    order = sorted((k for k in range(len(words)) if words[k]), key=lambda k: len(words[k]))
    for _, group in itertools.groupby(order, key=lambda k: len(words[k])):
        group = list(group)
        for a in range(0, len(group), 256):
            part = group[a:a + 256]
            x = jnp.array([model.input_encoder.encode([bos, *words[k]]) for k in part])
            for k, v in zip(part, model.output_encoder.decode(np.asarray(forward(model.params, x)).tolist())):
                answers[k] = v
    print(json.dumps({
        "layers": c.num_layers, "heads": c.num_heads, "width": len(model.residual_labels), "key_size": c.key_size,
        "mlp": c.mlp_hidden_size, "seconds": round(seconds, 2),
        "parameters": int(sum(w.size for layer in model.params.values() for w in layer.values())),
        "answers": "".join("1" if a else "0" for a in answers)}))


def save(path, model, scope, bos, n):
    import dataclasses
    import os
    import numpy as np
    c = dataclasses.asdict(model.model_config)
    values = model.output_encoder.encoding_map
    out = scope["program"].label
    config = {
        "num_layers": c["num_layers"], "num_heads": c["num_heads"], "key_size": c["key_size"],
        "mlp_hidden_size": c["mlp_hidden_size"], "causal": c["causal"], "max_length": n, "bos": bos,
        "alphabet": scope["alphabet"], "accepts_empty_word": scope["accepts_empty_word"],
        "token_ids": [[t, i] for t, i in model.input_encoder.encoding_map.items()],
        # residual coordinates that encode the output, in the order of its values
        "output": [[bool(v), model.residual_labels.index(f"{out}:{v}")] for v in sorted(values, key=values.get)],
        "residual_labels": model.residual_labels}
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    arrays = {f"{layer}/{name}": np.asarray(w) for layer, ws in model.params.items() for name, w in ws.items()}
    with open(path, "wb") as f:
        np.savez_compressed(f, config=np.array(json.dumps(config)), **arrays)


def run(path, words):
    import numpy as np
    z = np.load(path)
    c = json.loads(str(z["config"]))
    w = {k: z[k] for k in z.files if k != "config"}
    get = lambda layer, name: next(v for k, v in w.items() if k.endswith(f"{layer}/{name}"))
    ids = dict(map(tuple, c["token_ids"]))
    h, d = c["num_heads"], c["key_size"]
    for word in words:
        letters = word.split() if " " in word else list(word)
        if len(letters) > c["max_length"]:
            sys.exit(f"{word}: longer than {c['max_length']} letters, the length the model was compiled for")
        if any(x not in c["alphabet"] for x in letters):
            sys.exit(f"{word}: letters must be from {' '.join(c['alphabet'])}")
        if not letters:
            print("true" if c["accepts_empty_word"] else "false")
            continue
        t = len(letters) + 1
        x = get("token_embed", "embeddings")[[ids[c["bos"]], *(ids[a] for a in letters)]]
        x = x + get("pos_embed", "embeddings")[:t]
        lin = lambda layer, y: y @ get(layer, "w") + get(layer, "b")
        for k in range(c["num_layers"]):
            q, key, v = (lin(f"layer_{k}/attn/{p}", x).reshape(t, h, d) for p in ("query", "key", "value"))
            a = np.einsum("ihd,jhd->hij", q, key) / np.sqrt(d)
            if c["causal"]:
                a = np.where(np.tril(np.ones((t, t), bool)), a, -1e30)
            a = np.exp(a - a.max(-1, keepdims=True))
            a /= a.sum(-1, keepdims=True)
            x = x + lin(f"layer_{k}/attn/linear", np.einsum("hij,jhd->ihd", a, v).reshape(t, h * d))
            x = x + lin(f"layer_{k}/mlp/linear_2", np.maximum(lin(f"layer_{k}/mlp/linear_1", x), 0))
        values, at = zip(*c["output"])
        print("true" if values[int(np.argmax(x[-1, list(at)]))] else "false")


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "compile":
        compile_job(sys.argv[2])
    elif len(sys.argv) >= 3 and sys.argv[1] == "run":
        run(sys.argv[2], sys.argv[3:])
    else:
        sys.exit(__doc__)
