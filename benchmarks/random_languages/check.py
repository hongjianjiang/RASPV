#!/usr/bin/env python3
"""Check the references of the random languages, and translate them to D-RASP.

    python3 benchmarks/random_languages/check.py -j 3

For each C-RASP reference of draw.py: it labels every recorded word (all short words and the samples) as the
membership function does; `raspv crasp translate --to drasp` turns it into references/drasp/NAME.json; and
Kind2 decides whether the two are equivalent. Writes references/manifest.json with the checksum of the set:
the SHA-256 over the sorted lines "NAME reference-sha256 train-sha256 test-sha256 exhaustive-sha256".
"""
import argparse
import hashlib
import json
import subprocess
import tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]


def raspv(*args):
    return subprocess.run([str(ROOT / 'raspv'), *map(str, args)], cwd=ROOT, capture_output=True, text=True)


def check(job):
    name, entry = job
    source = HERE / 'references/crasp' / f'{name}.crasp'
    target = HERE / 'references/drasp' / f'{name}.json'
    with tempfile.NamedTemporaryFile('w', suffix='.csv') as union:
        for split in ('exhaustive', 'train', 'test'):
            data = (HERE / 'data' / name / f'{split}.csv').read_bytes()
            assert hashlib.sha256(data).hexdigest() == entry[split]['sha256'], (name, split)
            union.write(data.decode())
        union.flush()
        r = raspv('crasp', 'score', source, union.name, '--json')
    score = json.loads(r.stdout) if r.returncode == 0 else {'error': r.stderr[-300:]}
    t = raspv('crasp', 'translate', source, '--to', 'drasp', '--json', '--out', target)
    v = raspv('drasp', 'verify', 'equivalent', target, source, '--timeout', 120) if t.returncode == 0 else t
    return name, {'words': score.get('words'), 'correct': score.get('correct'), 'error': score.get('error'),
                  'drasp_sha256': hashlib.sha256(target.read_bytes()).hexdigest() if target.exists() else None,
                  'equivalent': (v.stdout.strip().splitlines() or [v.stderr[-300:]])[-1]}


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('-j', '--jobs', type=int, default=2)
    jobs = json.loads((HERE / 'data/manifest.json').read_text())['languages']
    (HERE / 'references/drasp').mkdir(parents=True, exist_ok=True)
    with ThreadPoolExecutor(ap.parse_args().jobs) as pool:
        records = dict(pool.map(check, jobs.items()))
    lines = [' '.join([n, e['reference_sha256']] + [e[s]['sha256'] for s in ('train', 'test', 'exhaustive')]) for n, e in sorted(jobs.items())]
    digest = hashlib.sha256('\n'.join(lines).encode()).hexdigest()
    (HERE / 'references/manifest.json').write_text(json.dumps({'set_sha256': digest, 'references': records}, indent=1) + '\n')
    for n, r in records.items():
        if r['words'] is None or r['words'] != r['correct'] or r['equivalent'] != 'PROVED':
            print(n, r)
    print(f"{sum(r['words'] == r['correct'] is not None for r in records.values())} of {len(records)} label all words as the "
          f"membership function; {sum(r['equivalent'] == 'PROVED' for r in records.values())} translations proved; set {digest}")


if __name__ == '__main__':
    main()
