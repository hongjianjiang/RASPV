"""Every proved program on the recorded words outside its 300 training words and outside the words that the loop added."""
import json,subprocess,tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
HERE=Path(__file__).resolve().parent; S=str(HERE)+'/'; M=F=HERE.parents[3]
def load(d):
    rs=[json.loads(l) for f in (Path(d)/'runs').glob('*.jsonl') for l in f.read_text().splitlines()]
    return {(r['language'],r['seed']):r for r in rs}
J={l.split()[1]:l.split()[0] for l in (M/'benchmarks/drasp/results/synth-drasp-search-all-20261230/JOBS').read_text().splitlines()}
with tempfile.TemporaryDirectory() as t:
    lines=[]; cache={}
    for c in ('known75','new44/bottom-up-0','new44/bottom-up-40','new44/growing-0','new44/growing-40'):
        for (l,s),r in sorted(load(S+c).items()):
            if r['outcome']!='PROVED': continue
            if l not in cache:
                d=F/'benchmarks/random_languages/data'/l if c!='known75' else M/('benchmarks/learning/'+J[l] if J[l] in('classic','flare') else 'benchmarks/literature/data')/l
                train=[x for x in (d/'train.csv').read_text().splitlines() if x.strip() and x.strip() not in('+,','-,')][:300]
                cache[l]=sorted({x for f in d.glob('*.csv') if f.name!='train.csv' for x in f.read_text().splitlines()}-set(train))
            added={x['label']+','+x['counterexample'] for x in r['log'] if 'counterexample' in x}|{w[0]+','+w[1:] for x in r['log'] for w in x.get('more',[])}
            w=Path(t)/f'{len(lines)}.csv'; w.write_text('\n'.join(x for x in cache[l] if x not in added)+'\n')
            p=json.loads((Path(S)/c/'programs'/f'{l}.drasp.s{s}.json').read_text()); p['positions']=max(p.get('positions',0),1000)
            q=Path(t)/f"{c.replace('/','_')}__{l}.s{s}.json"; q.write_text(json.dumps(p)); lines.append(f'{q} {w}')
    part=lambda i: subprocess.run(['java','-Xss64m','-cp',str(F/'cli/target/scala-3.7.3/raspv.jar'),S+'HeldOut.java'],input='\n'.join(lines[i::4]),text=True,capture_output=True,check=True).stdout.splitlines()
    with ThreadPoolExecutor(4) as x: rows=[r.split() for o in x.map(part,range(4)) for r in o]
    assert len(rows)==len(lines)
    for c in ('known75','new44_bottom-up-0','new44_bottom-up-40','new44_growing-0','new44_growing-40'):
        rs=[r for r in rows if Path(r[0]).name.startswith(c+'__')]
        print(c,len(rs),'programs',sum(int(r[2]) for r in rs),'checks, fewest',min(int(r[2]) for r in rs),'wrong',[(Path(r[0]).name,r[3]) for r in rs if r[3]!='0'],flush=True)
