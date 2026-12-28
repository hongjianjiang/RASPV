#!/usr/bin/env python3
"""Compile reference and learned programs into transformers with Tracr (raspv ... compile --backend tracr).

    tracr_check.py run [--part K/N] --out OUT.jsonl     (TRACR_PYTHON names the Python with Tracr, see README.md)
    tracr_check.py summarize OUT.jsonl...

Programs: the Classic references; for every Classic and FLaRe language and learner, the first synthesized program that
RASPV proved equivalent to the reference; and for every such language the first learned program that RASPV refuted
with a word short enough for the transformer.  raspv compares each transformer with the evaluator on words up to
--max-length; for a refuted program, the saved weights also read the counterexample.
"""
import argparse
import glob
import json
import os
import re
import subprocess
import sys
import tempfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RESULTS = "benchmarks/learning/results"
SIZES = re.compile(r"d_model (\d+), (\d+) layers of (\d+) attention heads?, key size (\d+), FFN width (\d+), "
                   r"(\d+) parameters, for words up to length (\d+); compiled by Tracr in ([\d.]+) s")


def programs(max_length):
    out = [dict(kind="reference", learner=p.rsplit(".", 1)[1], language=Path(p).stem, program=p)
           for ext in ("crasp", "brasp") for p in sorted(glob.glob(f"benchmarks/learning/reference/classic/*.{ext}"))]
    seen = set()
    for group in ("classic", "flare"):
        for f in sorted(glob.glob(f"{RESULTS}/synth-20261222/{group}.*.jsonl")):
            for line in open(f):
                r = json.loads(line)
                p = f"{RESULTS}/synth-20261222/programs/{r['language']}.{r['learner']}.s{r['seed']}.{r['learner']}"
                if r["outcome"] == "PROVED" and os.path.exists(p) and (r["learner"], r["language"]) not in seen:
                    seen.add((r["learner"], r["language"]))
                    out.append(dict(kind="proved", learner=r["learner"], language=r["language"], program=p,
                                    reference=r["reference"]))
    seen = set()
    for run, learner in (("crasp-round1-20261222", "crasp"), ("full-20261127", "brasp")):
        for group in ("classic", "flare"):
            for line in open(f"{RESULTS}/{run}/{group}.jsonl"):
                r = json.loads(line)
                v = r.get("verify") or {}
                if r["learner"] != learner or r.get("learn_status") != "fits" or v.get("verdict") != "NOT PROVED":
                    continue
                word = next((x.split(":")[1].split() for x in v["log"] if x.startswith("counterexample:")), None)
                if not word or word[0].startswith("(") or len(word) > max_length or (learner, r["language"]) in seen:
                    continue
                seen.add((learner, r["language"]))
                out.append(dict(kind="refuted", learner=learner, language=r["language"], program=r["program"],
                                reference=v["reference"], counterexample="".join(word)))
    return out


def raspv(*args, **kw):
    return subprocess.run(["./raspv", *map(str, args)], capture_output=True, text=True, **kw)


def accepts(program, word):
    r = raspv(program.rsplit(".", 1)[1], "eval", program, word)
    return {"true": True, "false": False, "accept": True, "reject": False}[r.stdout.split()[-1].lower()]


def run(a):
    k, n = map(int, a.part.split("/"))
    with open(a.out, "w") as f:
        for item in programs(a.max_length)[k::n]:
            with tempfile.TemporaryDirectory() as tmp:
                npz = f"{tmp}/model.npz"
                start = time.time()
                try:
                    r = raspv(item["learner"], "compile", item["program"], "--backend", "tracr", "--max-length",
                              a.max_length, "--out", npz, timeout=a.timeout)
                    text = r.stdout + r.stderr
                    item["verdict"] = r.stdout.split()[-1] if r.stdout.split() else "ERROR"
                    if m := SIZES.search(r.stderr):
                        item.update(zip(("width", "layers", "heads", "key_size", "mlp", "parameters", "max_length"),
                                        map(int, m.groups()[:7])), tracr_seconds=float(m[8]))
                    if item["verdict"] == "AGREES":
                        m = re.search(r"all (\d+) words up to length (\d+) and (\d+) random", text)
                        item.update(words=int(m[1]) + int(m[3]), check_length=int(m[2]), random_words=int(m[3]))
                    else:
                        item["log"] = text[-600:]
                except subprocess.TimeoutExpired:
                    item["verdict"] = "TIMEOUT"
                item["seconds"] = round(time.time() - start, 1)
                if item["kind"] == "refuted" and os.path.exists(npz):
                    word = item["counterexample"]
                    r = subprocess.run([os.environ.get("TRACR_PYTHON", "python3"), "cli/tracr/raspv_tracr.py", "run",
                                        npz, word], capture_output=True, text=True, check=True)
                    item["transformer_accepts"] = r.stdout.strip() == "true"
                    item["program_accepts"] = accepts(item["program"], word)
                    item["reference_accepts"] = accepts(item["reference"], word)
            f.write(json.dumps(item) + "\n")
            f.flush()
            print(item["kind"], item["program"], item["verdict"], item["seconds"], flush=True)


def summarize(files):
    rows = [json.loads(x) for f in files for x in open(f)]
    for kind in ("reference", "proved", "refuted"):
        for learner in ("crasp", "brasp"):
            r = [x for x in rows if (x["kind"], x["learner"]) == (kind, learner)]
            ok = [x for x in r if x["verdict"] == "AGREES"]
            if not ok:
                continue
            span = lambda key: f"{min(x[key] for x in ok)}-{max(x[key] for x in ok)}"
            print(f"{kind} {learner}: {len(ok)} of {len(r)} agree; layers {span('layers')}, heads {span('heads')}, "
                  f"width {span('width')}, parameters {span('parameters')}, Tracr {span('tracr_seconds')} s")
    r = [x for x in rows if x["kind"] == "refuted" and "transformer_accepts" in x]
    wrong = [x for x in r if x["transformer_accepts"] == x["program_accepts"] != x["reference_accepts"]]
    print(f"refuted: on {len(wrong)} of {len(r)} counterexamples the transformer is wrong like its program")
    for x in rows:
        if x["verdict"] != "AGREES":
            print(x["verdict"], x["program"], x.get("log", "")[-300:])


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    s = p.add_subparsers(dest="action", required=True)
    q = s.add_parser("run")
    q.add_argument("--part", default="0/1")
    q.add_argument("--out", required=True, type=os.path.abspath)
    q.add_argument("--max-length", type=int, default=10)
    q.add_argument("--timeout", type=int, default=600)
    q = s.add_parser("summarize")
    q.add_argument("files", nargs="+", type=os.path.abspath)
    a = p.parse_args()
    os.chdir(ROOT)
    run(a) if a.action == "run" else summarize(a.files)
