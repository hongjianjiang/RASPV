"""After the loop, on a last candidate that Kind2 left undecided: the checks of chc-build2-20261229 (drasp_horn.py,
set B), 120 s each. chc (Eldarica and Z3) is the check of the paper; kind2-ts is only recorded. short-words asks
drasp verify with its 5 s search for a short counterexample, which counts only where solver is "search".

  python3 after.py RECORD.jsonl PROGRAM.json OUT.jsonl"""
import json, os, sys
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, 'benchmarks/drasp')
import drasp_horn

record, program, out = sys.argv[1:]
r = json.loads(Path(record).read_text())
if r['outcome'] not in ('UNKNOWN', 'timeout') or not r['log'] or r['log'][-1]['verify'] in ('PROVED', 'NOT PROVED'):
    sys.exit(0)
check = {'id': f"{r['language']}.s{r['seed']}", 'kind': 'synthesis', 'program': program, 'reference': r['reference'],
         'kind2': r['log'][-1]['verify']}
with open(out, 'w') as f:
    for name, route, search, timeout in (('chc', 'chc', '0', 120), ('kind2-ts', 'kind2-ts', '0', 120), ('short-words', 'chc', '1', 10)):
        os.environ.update(RASPV_CHC_SEARCH=search, RASPV_CHC_LEMMAS='1')
        f.write(json.dumps({'check': name, **drasp_horn.run(check, SimpleNamespace(set='B', route=route, timeout=timeout), None)}) + '\n')
        f.flush()
