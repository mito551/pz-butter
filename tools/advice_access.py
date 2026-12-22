"""Flag ZombieBuddy/ByteBuddy advice that touches non-public members of its own jar (inlined into the target: IllegalAccessError)."""
import sys,zipfile,subprocess,re
import os
JP=os.path.join(os.environ.get('JDK','/usr/lib/jvm/java-25-openjdk'),'bin','javap')
def scan(jar):
    names=[n[:-6] for n in zipfile.ZipFile(jar).namelist() if n.endswith('.class') and not n.startswith('META-INF')]
    if not names: return []
    out=subprocess.run([JP,'-v','-p','-cp',jar]+[n.replace('/','.') for n in names],capture_output=True,text=True).stdout
    classes={}
    for block in re.split(r'(?m)^Classfile ',out)[1:]:
        this=re.search(r'this_class: #\d+\s+// (\S+)',block)[1]
        cflags=re.search(r'(?m)^  flags: \(0x\w+\)(.*)$',block)[1]
        body=block[block.index('\n{')+2:block.rindex('\n}')]
        members={}
        for m in re.split(r'\n\s*\n',body):
            lines=m.strip('\n').split('\n'); head=lines[0].strip()
            d=re.search(r'descriptor: (\S+)',m); f=re.search(r'flags: \(0x\w+\)(.*)',m)
            if not d or not f: continue
            nm='<init>' if re.search(r'\b%s\('%re.escape(this.replace('/','.')),head) else re.search(r'([\w$]+)\s*(\(|;)',head)
            nm=nm if isinstance(nm,str) else (nm[1] if nm else '<clinit>')
            members[(nm,d[1])]=(f[1],m)
        classes[this]=(cflags,members)
    bad=[]
    for cls,(_,members) in classes.items():
        for (nm,desc),(_,text) in members.items():
            if not re.search(r'(Patch\$On(Enter|Exit)|Advice\$OnMethod(Enter|Exit))',text): continue
            for kind,ref in re.findall(r'(?m)^\s+\d+: (getstatic|putstatic|getfield|putfield|invoke\w+|new|invokedynamic)\s.*?// (?:Field|Method|InterfaceMethod|class|InvokeDynamic) (.+)$',text):
                if kind=='invokedynamic':
                    if 'makeConcatWithConstants' not in ref: bad.append((cls,nm,'lambda/indy '+ref))   # plain string joining is fine
                    continue
                if kind=='new':
                    t=ref.strip('"')
                    if t in classes and 'ACC_PUBLIC' not in classes[t][0]: bad.append((cls,nm,'non-public class '+t))
                    continue
                m=re.match(r'(?:"?([\w/$]+)"?\.)?"?([\w$<>]+)"?:(\S+)',ref)
                if not m: continue
                owner=m[1] or cls; key=(m[2],m[3])
                if owner not in classes: continue
                if 'ACC_PUBLIC' not in classes[owner][0]: bad.append((cls,nm,'non-public class '+owner))
                elif key in classes[owner][1] and 'ACC_PUBLIC' not in classes[owner][1][key][0]: bad.append((cls,nm,f'non-public {owner}.{key[0]}'))
    return sorted(set(bad))
n=0
for jar in sys.argv[1:]:
    for b in scan(jar): n+=1; print(jar.split('/mods/')[-1],*b)
print(f'{len(sys.argv)-1} jars scanned, {n} problems')
sys.exit(1 if n else 0)
