#!/usr/bin/env python3
"""Scores every proved program of runs/ on test.csv and exhaustive.csv, without the empty word. Programs with the
same text for one language and dialect are scored once. Run from the root of the repository; writes heldout.json."""
import collections, json, re, subprocess, tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
W = Path(__file__).resolve().parent
T = Path(tempfile.mkdtemp())
EXT = {'rasp': 'rasp', 'rasp-l': 'py', 's-rasp': 'srasp'}
groups, nofile = collections.defaultdict(list), []
for f in sorted((W / 'runs').glob('*.jsonl')):
    s, d, l = f.name[:-6].split('.')
    for r in map(json.loads, f.open()):
        if r['outcome'] == 'PROVED':
            p = W / 'runs/programs' / f"{l}.{d}.s{r['seed']}.{EXT[d]}"
            groups[s, d, l, p.read_text()].append((r['seed'], p))
jobs = []
for (s, d, l, _), ps in groups.items():
    b = Path('benchmarks/learning') / s if s in ('classic', 'flare') else Path('benchmarks/literature/data')
    found = False
    for t in ('test.csv', 'exhaustive.csv'):
        q = b / l / t
        if not q.exists(): continue
        found = True
        o = T / f'{s}.{l}.{t}'
        if not o.exists():
            o.write_text(''.join(x for x in q.open() if x.strip() not in ('+,', '-,')))
        jobs.append((s, d, l, t, [x for x, _ in ps], ps[0][1], o))
    if not found: nofile.append((s, d, l))
def go(j):
    r = subprocess.run(['./raspv', 'rasp', 'score', str(j[5]), str(j[6]), '--dialect', j[1]], capture_output=True, text=True)
    out = (r.stdout + r.stderr).strip()
    m = re.search(r'(\d+)\s*(?:/|of)\s*(\d+)', out)
    return dict(set=j[0], dialect=j[1], language=j[2], file=j[3], seeds=j[4], correct=int(m[1]) if m else None,
                words=int(m[2]) if m else None, lines=sum(1 for _ in j[6].open()), output=out[-200:])
with ThreadPoolExecutor(5) as e:
    res = list(e.map(go, jobs))
json.dump(res, (W / 'heldout.json').open('w'), indent=0)
bad = [r for r in res if r['correct'] is None or r['correct'] != r['words'] or r['words'] != r['lines']]
print('proved runs', sum(map(len, groups.values())), 'distinct programs', len(groups), 'without held-out file', len(nofile),
      'files', len(res), 'words', sum(r['words'] or 0 for r in res), 'bad', len(bad))
for r in bad[:10]: print(r)
