"""The totals of README.md: python3 sum.py [SEED...] (default 1)."""
import json,glob,collections,statistics,sys
from pathlib import Path
S=Path(__file__).resolve().parent; M=S.parents[3]; seeds=set(map(int,sys.argv[1:] or ['1']))
nm={'PROVED':'proved','NOT PROVED':'refuted','UNKNOWN':'undecided'}
def load(d,l): return {(r['language'],r['seed']):r for f in (d/'runs').glob(f'*.{l}.*.jsonl') for r in map(json.loads,open(f)) if r['learner']==l and r['seed'] in seeds}
def show(n,R):
    c=collections.Counter(nm.get(r['outcome'],r['outcome']) for r in R.values()); by=collections.Counter(k[0] for k,r in R.items() if r['outcome']=='PROVED')
    print(f"{n:34}",len(R),dict(c),'langs',len(by),'all',sum(v==len(seeds) for v in by.values()),'median',statistics.median(r['seconds'] for r in R.values()),'hours',round(sum(r['seconds'] for r in R.values())/3600,2))
    return {k for k,r in R.items() if r['outcome']=='PROVED'}
P=lambda R:[(k[0],k[1],nm.get(r['outcome'],r['outcome'])) for k,r in sorted(R.items()) if r['outcome']!='PROVED']
for l in ('rasp','rasp-l','s-rasp','crasp-search'):
    n=load(S/'known-growing',l); q=show('75 new '+l,n)
    if l!='crasp-search':
        o=load(M/'benchmarks/variants/results/learn-seeds1-5-20261230',l); p=show('75 recorded '+l,o); print('   gained',len(q-p),'lost',sorted(p-q))
    print('   not proved',P(n))
for l in ('rasp','rasp-l','s-rasp','crasp-search'):
    o=load(S/'new-bottom-up',l); n=load(S/'new-growing',l); p=show('44 old '+l,o); q=show('44 new '+l,n); print('   gained',len(q-p),'lost',sorted(p-q)); print('   not proved',P(n))
