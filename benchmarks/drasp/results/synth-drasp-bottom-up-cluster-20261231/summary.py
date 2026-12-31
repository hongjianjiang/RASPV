#!/usr/bin/env python3
"""D-RASP synthesis on 75 languages, seeds 1-5, with the short-word search on the cluster: the bottom-up learner (runs/, after/)
against the two-layer learner (../synth-drasp-search-all-20261230), and the verdicts of the bottom-up learner on the Mac.
--held-out runs every proved program on the words that are not in the 300 training words."""
import collections, json, statistics, subprocess, sys, tempfile
from concurrent.futures import ThreadPoolExecutor
from math import comb
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
OLD = HERE.parent / 'synth-drasp-search-all-20261230'
MAC = HERE.parent / 'synth-drasp-bottom-up-20261231'
jobs = [l.split() for l in (HERE / 'JOBS').read_text().splitlines()]
bench = {l: s for s, l, _ in jobs}
keys = [(l, int(i)) for _, l, i in jobs]
jsonl = lambda f: [json.loads(l) for l in f.read_text().splitlines()]


def key(r):
    l, s = r['id'].rsplit('.s', 1)
    return l, int(s)


runs = {'two-layer': {(r['language'], r['seed']): r for f in (OLD / 'runs').glob('*.jsonl') for r in jsonl(f)},
        'bottom-up': {(r['language'], r['seed']): r for f in (HERE / 'runs').glob('*.jsonl') for r in jsonl(f)}}
after = {m: {n: {} for n in ('chc', 'kind2-ts', 'short-words')} for m in ('two-layer', 'bottom-up')}
for m, D in (('two-layer', OLD), ('bottom-up', HERE)):
    for f in (D / 'after').glob('*.jsonl'):
        for r in jsonl(f):
            after[m][r['check']][key(r)] = r
missing = [k for k in keys if k not in runs['bottom-up']]
if missing:
    print('MISSING', len(missing), missing[:10])
    keys = [k for k in keys if k not in missing]
loop, final = {}, {}
for m in runs:
    loop[m], final[m] = {}, {}
    for k in keys:
        r = runs[m][k]
        last = r['log'][-1]['verify'] if r['log'] else 'none'
        v = {'PROVED': 'proved', 'NOT PROVED': 'refuted'}.get(last, 'undecided')
        if {'PROVED': 'proved', 'NOT PROVED': 'refuted', 'UNKNOWN': 'undecided'}.get(r['outcome']) != v:
            print('OUTCOME AND LAST CANDIDATE DIFFER', m, k, r['outcome'], last)
        loop[m][k] = v
        if v == 'undecided':
            c = after[m]['chc'].get(k)
            if c is None:
                print('NO AFTER-LOOP CHECK', m, k)
            v = {'PROVED': 'proved', 'REFUTED': 'refuted'}.get(c and c['verdict'], v)
        final[m][k] = v


def tally(v, ks):
    c = collections.Counter(v[k] for k in ks)
    by = collections.Counter(k[0] for k in ks if v[k] == 'proved')
    return f"{c['proved']:4} proved {c['refuted']:3} refuted {c['undecided']:3} undecided; languages {len(by):2}, all five seeds {sum(n == 5 for n in by.values()):2}"


groups = [('all', keys)] + [(g, [k for k in keys if bench[k[0]] == g]) for g in ('classic', 'flare', 'expressivity', 'subregular')]
groups.append(('not classic', [k for k in keys if bench[k[0]] != 'classic']))
groups = [(g, ks) for g, ks in groups if ks]
for name, V in (('AS THE LOOP ENDS', loop), ('AFTER ELDARICA AND Z3', final)):
    print(name)
    for g, ks in groups:
        for m in runs:
            print(f"  {g:12} {len(ks):3} runs, {len({k[0] for k in ks}):2} languages  {m:9} {tally(V[m], ks)}")
        a = sum(V['bottom-up'][k] == 'proved' != V['two-layer'][k] for k in ks)
        b = sum(V['two-layer'][k] == 'proved' != V['bottom-up'][k] for k in ks)
        p = min(1, 2 * sum(comb(a + b, i) for i in range(min(a, b) + 1)) / 2 ** (a + b))
        print(f'  {"":12} proved runs gained {a}, lost {b}; two-sided sign test p = {p:.2g}')
for V, name in ((loop, 'loop'), (final, 'final')):
    print(name, 'changes (two-layer -> bottom-up):', dict(collections.Counter((V['two-layer'][k], V['bottom-up'][k]) for k in keys)))
    P = {m: {k[0] for k in keys if V[m][k] == 'proved'} for m in runs}
    print('  languages only bottom-up:', sorted(P['bottom-up'] - P['two-layer']), ' only two-layer:', sorted(P['two-layer'] - P['bottom-up']), ' neither:', sorted({k[0] for k in keys} - P['bottom-up'] - P['two-layer']))
print('final lost:', [f'{k[0]}.s{k[1]} -> {final["bottom-up"][k]}' for k in keys if final['two-layer'][k] == 'proved' != final['bottom-up'][k]])
print('final gained:', [f'{k[0]}.s{k[1]}' for k in keys if final['bottom-up'][k] == 'proved' != final['two-layer'][k]])
for g, ks in groups:
    for m in runs:
        rs = [runs[m][k] for k in ks]
        log = [x for r in rs for x in r['log']]
        print(f"  {g:12} {m:9} counterexamples {dict(collections.Counter(x.get('verify_route', 'kind2') for x in log if 'counterexample' in x))}; "
              f"rounds {len(log)}; hours {sum(r['seconds'] for r in rs) / 3600:.1f} (learn {sum(x['learn_seconds'] for x in log) / 3600:.1f}, "
              f"verify {sum(x['verify_seconds'] for x in log) / 3600:.1f}); median s {statistics.median(r['seconds'] for r in rs):.0f}")
for m in runs:
    A, un = after[m], [k for k in keys if loop[m][k] == 'undecided']
    print(m, 'undecided after the loop', len(un), {n: dict(collections.Counter((A[n][k]['verdict'], A[n][k].get('solver')) if n != 'short-words'
          else ('refuting short word' if A[n][k].get('solver') == 'search' and A[n][k]['verdict'] == 'REFUTED' else 'none') for k in un if k in A[n])) for n in A})
    still = [k for k in keys if final[m][k] == 'undecided']
    ts = collections.Counter(A['kind2-ts'][k]['verdict'] for k in still if k in A['kind2-ts'])
    sw = [k for k in still if A['short-words'].get(k, {}).get('solver') == 'search']
    print('  still undecided after Eldarica and Z3:', len(still), '; kind2-ts on these', dict(ts), '; refuting short word (5 s)', len(sw))
    print('  contradictions:', [k for k in un if len({A[n][k]['verdict'] for n in A if k in A[n]} & {'PROVED', 'REFUTED'}) == 2])
mac = {(r['language'], r['seed']): r for f in (MAC / 'runs').glob('*.jsonl') for r in jsonl(f)}
name = {'PROVED': 'proved', 'NOT PROVED': 'refuted', 'UNKNOWN': 'undecided'}
same = lambda k: (HERE / 'programs' / f'{k[0]}.drasp.s{k[1]}.json').read_bytes() == (MAC / 'programs' / f'{k[0]}.drasp.s{k[1]}.json').read_bytes()
print('Mac verdict -> cluster verdict, as the loop ends:', [f"{k[0]}.s{k[1]} {name.get(mac[k]['outcome'])} -> {loop['bottom-up'][k]}" for k in keys if name.get(mac[k]['outcome']) != loop['bottom-up'][k]])
print('  same last program as on the Mac:', sum(map(same, keys)), 'of', len(keys))
for m, D in (('two-layer', OLD), ('bottom-up', HERE)):
    n = [len(json.loads((D / 'programs' / f'{k[0]}.drasp.s{k[1]}.json').read_text())['ops']) for k in keys if final[m][k] == 'proved']
    print(f'  operations of the proved programs, {m}: median {statistics.median(n):g}, max {max(n)}')
if '--held-out' in sys.argv:
    with tempfile.TemporaryDirectory() as tmp:
        lines, words = [], {}
        for l in sorted({k[0] for k in keys}):
            d = ROOT / ('benchmarks/learning/' + bench[l] if bench[l] in ('classic', 'flare') else 'benchmarks/literature/data') / l
            train = set([r for r in (d / 'train.csv').read_text().splitlines() if r.strip() and r.strip() not in ('+,', '-,')][:300])
            held = sorted({r for f in d.glob('*.csv') if f.name != 'train.csv' for r in f.read_text().splitlines()} - train)
            words[l] = Path(tmp) / f'{l}.csv'
            words[l].write_text('\n'.join(held) + '\n')
        for m, D in (('two-layer', OLD), ('bottom-up', HERE)):
            for l, s in keys:
                if final[m][l, s] == 'proved':
                    p = json.loads((D / 'programs' / f'{l}.drasp.s{s}.json').read_text())
                    if 'positions' in p:  # words longer than the samples
                        p['positions'] = max(p['positions'], 1000)
                    q = Path(tmp) / f'{m}.{l}.s{s}.json'
                    q.write_text(json.dumps(p))
                    lines.append(f'{q} {words[l]}')
        part = lambda i: subprocess.run(['java', '-Xss64m', '-cp', 'cli/target/scala-3.7.3/raspv.jar', str(OLD / 'HeldOut.java')], cwd=ROOT,
                                        input='\n'.join(lines[i::4]), text=True, capture_output=True, check=True).stdout.splitlines()
        with ThreadPoolExecutor(4) as pool:
            rows = [r.split() for o in pool.map(part, range(4)) for r in o]
        assert len(rows) == len(lines)
        for m in runs:
            rs = [r for r in rows if Path(r[0]).name.startswith(m + '.')]
            print(f'held out, {m}: {len(rs)} proved programs, {sum(int(r[2]) for r in rs)} checks, fewest words {min(int(r[2]) for r in rs)}, '
                  f'programs with a wrong word {[(Path(r[0]).name, r[3]) for r in rs if r[3] != "0"]}')
