# Ever(x) as a recursive rule  B = S | (1 <= C), C = #<(1) B   becomes   B = 1 <= C, C = S ? 1 : 0  (a count)
import re,sys,os,glob
W=sys.argv[1]; os.makedirs(W+'/rw',exist_ok=True); n=k=0
for f in sorted(glob.glob(W+'/out/*.crasp')):
    if os.path.exists(f[:-6]+'.json'): continue
    lines=open(f).read().splitlines(); R=dict(l.split(' = ',1) for l in lines if ' = ' in l); uses=lambda c:[x for x in R if re.search(r'\b'+c+r'\b',R[x])]
    extra=[]; left=False
    for c in list(R):
        m=re.fullmatch(r'#<\(1\) (B\d+)',R[c])
        if not m or not re.search(r'\b'+c+r'\b',R[m[1]]): continue
        s=re.fullmatch(r'(!?\w+) \| \(1 <= '+c+r'\)',R[m[1]])
        if s and uses(c)==[m[1]]:
            i='E'+c[1:]; extra.append((i,s[1])); R[m[1]]='1 <= '+c; R[c]='# B9'+c[1:]+'99'; extra[-1]=('B9'+c[1:]+'99',s[1])
        else: left=True
    n+=1
    if left: continue
    k+=1
    al=[l for l in lines if l.startswith('ALPHABET')]
    B=[x for x in R if x.startswith('B') or x=='Out']; C=[x for x in R if x.startswith('C')]
    open(W+'/rw/'+os.path.basename(f),'w').write('\n'.join(al+['']+[y for x in B for y in ([f'{a} = {b}' for a,b in extra if R.get(x)=='1 <= C'+a[2:-2]]+[f'{x} = {R[x]}'])]+['']+[f'{x} = {R[x]}' for x in C])+'\n')
print(n,'refused programs seen;',k,'have only "some earlier position" recursion')
