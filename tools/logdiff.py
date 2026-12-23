import re,sys,collections
def lines(p):
    c=collections.Counter(); ex={}
    for l in open(p,errors='replace'):
        m=re.search(r'f:\d+> (.*)',l)
        t=(m.group(1) if m else l).strip()
        m=re.match(r'\s*(\[[A-Za-z][^\]]{1,40}\])\s*(.*)',t)
        if not m or m.group(1).startswith(('[PZButter','[pz-luajit','[LuaBudget')): continue
        k=m.group(1)+' '+re.sub(r'0x[0-9a-f]+|\d+(\.\d+)?','#',m.group(2))[:110]
        c[k]+=1; ex.setdefault(k,t[:260])
    return c,ex
a=[lines(p) for p in open(sys.argv[1]).read().split()]; b=[lines(p) for p in open(sys.argv[2]).read().split()]
def share(k,xs): return sum(k in x[0] for x in xs)/len(xs)
keys=set().union(*[set(x[0]) for x in a+b])
def show(title,p,q):
    print('==',title)
    for k in sorted(keys):
        sp,sq=share(k,p),share(k,q)
        if sp>=0.5 and sq<=0.1: print('%3d%%/%3d%% %s'%(sp*100,sq*100,next(x[1][k] for x in p if k in x[1])))
print(len(a),'off',len(b),'on'); show('mostly with PZ Butter',b,a); show('mostly without PZ Butter',a,b)
