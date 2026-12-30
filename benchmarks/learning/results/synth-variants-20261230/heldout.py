#!/usr/bin/env python3
"""Scores every proved program of seed 1 on test.csv and exhaustive.csv, without the empty word.
Run from the root of the repository."""
import tempfile
import json,glob,subprocess,re,os,collections
from concurrent.futures import ThreadPoolExecutor
R='benchmarks/learning/results/synth-variants-20261230/seed1/'
T=tempfile.mkdtemp()
ext={'rasp':'rasp','rasp-l':'py','s-rasp':'srasp'}; jobs=[]
for f in glob.glob(R+'*.jsonl'):
  s,d,l=f.split('/')[-1][:-6].split('.')
  if json.loads(open(f).readline())['outcome']!='PROVED': continue
  b='benchmarks/learning/'+s if s in('classic','flare') else 'benchmarks/literature/data'
  p=glob.glob(f'{R}programs/{l}.{d}.s1.{ext[d]}')[0]
  for t in ('test.csv','exhaustive.csv'):
    q=f'{b}/{l}/{t}'
    if not os.path.exists(q): continue
    o=f"{T}/ho.{s}.{d}.{l}.{t}"
    lines=[x for x in open(q) if x.strip() not in('+,','-,')]
    open(o,'w').writelines(lines); jobs.append((d,p,o,len(lines)))
def go(j):
  r=subprocess.run(['./raspv','rasp','score',j[1],j[2],'--dialect',j[0]],capture_output=True,text=True); return j,r.returncode,(r.stdout+r.stderr).strip()
c=collections.Counter()
with ThreadPoolExecutor(4) as e:
  for j,rc,out in e.map(go,jobs):
    ok=re.search(r'(\d+)\s*(?:/|of)\s*(\d+)',out)
    good=bool(ok) and ok[1]==ok[2]; c[good]+=1; c['words']+=j[3]
    if not good and c[False]<6: print(j[1:],rc,out[:300])
print(dict(c)); print(out)
