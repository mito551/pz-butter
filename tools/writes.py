#!/usr/bin/env python3
"""8b-2 F-SHARED triage aid: which target methods write anything, transitively through game code. Reads bytecode via javap.
usage: writes.py game.jar targets.md > out.tsv
(C-010: collect(jar, start, ops) is also used by runway.py; --reads there means getfield/getstatic instead of putfield/putstatic)    (targets.md: lines '| zombie.pkg.Class.method | hits |')
Limits, also printed: calls resolve on the named owner and its superclasses only (an override in a subclass is not followed:
such calls are counted in 'virtual'); overloads of one name are merged; writes in a constructor to its own new object are ignored."""
import re, subprocess, sys

MUTATORS = {"add", "addAll", "addFirst", "addLast", "put", "putAll", "putIfAbsent", "computeIfAbsent", "compute", "merge",
            "remove", "removeAll", "removeIf", "retainAll", "clear", "set", "offer", "poll", "push", "pop", "sort", "insert",
            "append", "enqueue", "dequeue", "fill", "reset", "release", "alloc"}
CONTAINERS = ("java/util/", "gnu/trove/", "zombie/util/list/", "zombie/util/Pool", "zombie/popman/ObjectPool")
GAME = ("zombie/", "se/krka/")
HEAD = re.compile(r"^(?:\S.*?\b)?(?:class|interface|enum|record)\s+([\w.$]+)(?:<.*?>)?(?:\s+extends\s+([\w.$]+))?")

def parse(text):
    """{class: (super, {method name: [instruction comment lines]})} from javap -c -p output."""
    out, cls, meth = {}, None, None
    for line in text.split("\n"):
        if line and not line[0].isspace():
            m = HEAD.match(line)
            if m:
                cls = m.group(1).replace(".", "/")
                out[cls] = ((m.group(2) or "java.lang.Object").replace(".", "/"), {})
                meth = None
            continue
        if cls and re.match(r"^  \S", line) and line.rstrip().endswith(";"):
            sig = line.strip()
            if "(" in sig:
                name = sig.split("(")[0].split()[-1].replace(".", "/")
                meth = "<init>" if name == cls else name
            elif sig.startswith("static {}"):
                meth = "<clinit>"
            else:
                meth = None
            if meth:
                out[cls][1].setdefault(meth, [])
            continue
        m = re.match(r"^\s+\d+: (\w+)\b[^/]*(?://\s*(.*))?$", line)
        if m and cls and meth:
            out[cls][1][meth].append((m.group(1), (m.group(2) or "").strip()))
    return out

def ref(comment, here):
    """'Method zombie/A.f:(I)V' / 'Field x:I' -> (owner, name)."""
    body = comment.split(" ", 1)[1].split(":")[0].replace('"', "")
    return tuple(body.rsplit(".", 1)) if "." in body else (here, body)

class Jar:
    def __init__(self, path):
        self.path, self.classes = path, {}
    def load(self, names):
        names = sorted(n for n in names if n not in self.classes)
        for i in range(0, len(names), 150):
            batch = names[i:i + 150]
            r = subprocess.run(["javap", "-c", "-p", "-cp", self.path] + [n.replace("/", ".") for n in batch], capture_output=True, text=True)
            got = parse(r.stdout)
            for n in batch:
                self.classes[n] = got.get(n)
    def find(self, owner, name):
        """(class that declares it, instructions) walking up the superclasses, loading as needed; None if not in game code."""
        while owner.startswith(GAME):
            self.load([owner])
            c = self.classes.get(owner)
            if c is None:
                return None
            if name in c[1]:
                return owner, c[1][name]
            owner = c[0]
        return None

def analyse(jar, start):
    """-> (writes: ordered list of 'where: what', virtual call count, unresolved set, methods walked)"""
    seen, todo, writes, virtual, unresolved = set(), [start], [], 0, set()
    while todo and len(writes) < 6 and len(seen) < 400:   # enough evidence, or too big to call read-only
        owner, name = todo.pop(0)
        found = jar.find(owner, name)
        if found is None:
            unresolved.add("%s.%s" % (owner, name))
            continue
        here, code = found
        if (here, name) in seen:
            continue
        seen.add((here, name))
        if not code:
            unresolved.add("%s.%s (no body)" % (here, name))
        where = "%s.%s" % (here.rsplit("/", 1)[-1], name)
        for op, comment in code:
            if op in ("putstatic", "putfield"):
                o, f = ref(comment, here)
                if not (name == "<init>" and op == "putfield" and o == here) and name != "<clinit>":
                    writes.append("%s: %s %s.%s" % (where, op, o.rsplit("/", 1)[-1], f))
            elif op.endswith("astore") and op not in ("astore",) and not re.match(r"astore_\d", op):
                writes.append("%s: array store (%s)" % (where, op))
            elif op == "monitorenter":
                writes.append("%s: monitorenter" % where)
            elif op.startswith("invoke") and op != "invokedynamic":
                o, f = ref(comment, here)
                if f in MUTATORS and o.startswith(CONTAINERS):
                    writes.append("%s: %s.%s()" % (where, o.rsplit("/", 1)[-1], f))
                elif o.startswith(GAME):
                    virtual += op in ("invokevirtual", "invokeinterface")
                    todo.append((o, f))
    return writes, virtual, unresolved, len(seen), bool(todo)

WRITE_OPS = ("putstatic", "putfield")
READ_OPS = ("getstatic", "getfield")

def collect(jar, start, ops):
    """-> (ordered fields 'owner.name' touched by `ops` anywhere under start, truncated). Same walk and limits as analyse."""
    seen, todo, fields = set(), [start], {}
    while todo and len(seen) < 400:
        owner, name = todo.pop(0)
        found = jar.find(owner, name)
        if found is None:
            continue
        here, code = found
        if (here, name) in seen:
            continue
        seen.add((here, name))
        for op, comment in code:
            if op in ops:
                o, f = ref(comment, here)
                if not (name == "<init>" and op == "putfield" and o == here) and name != "<clinit>":
                    fields["%s.%s" % (o, f)] = True
            elif op.startswith("invoke") and op != "invokedynamic":
                o, f = ref(comment, here)
                if o.startswith(GAME):
                    todo.append((o, f))
    return list(fields), bool(todo)

def demo():
    text = '''Compiled from "A.java"
public class zombie.A extends zombie.B {
  int x;
  public int read();
    Code:
       0: aload_0
       1: getfield      #7                  // Field x:I
       4: ireturn

  public void bump();
    Code:
       1: putfield      #7                  // Field x:I
       4: invokevirtual #9                  // Method zombie/A.read:()I
       7: iastore
}
class zombie.B {
  public void list(java.util.ArrayList);
    Code:
       1: invokevirtual #9                  // Method java/util/ArrayList.add:(Ljava/lang/Object;)Z
       4: astore_1
}
'''
    j = Jar(None)
    j.classes = parse(text)
    assert analyse(j, ("zombie/A", "read"))[0] == []
    assert analyse(j, ("zombie/A", "bump"))[0] == ["A.bump: putfield A.x", "A.bump: array store (iastore)"]
    assert analyse(j, ("zombie/A", "list"))[0] == ["B.list: ArrayList.add()"], "found in the superclass; astore_1 is not a write"
    print("demo ok")

def main(jarpath, targets):
    jar = Jar(jarpath)
    for line in open(targets):
        m = re.match(r"\| (zombie\.[\w.$]+)\.([\w<>$]+) \| (\d+) \|", line)
        if not m:
            continue
        cls, name, hits = m.group(1).replace(".", "/"), m.group(2), int(m.group(3))
        w, v, u, n, cut = analyse(jar, (cls, name))
        uniq = list(dict.fromkeys(w))
        print("\t".join([cls.rsplit("/", 1)[-1] + "." + name, str(hits), "WRITES" if w else "TOO-BIG" if cut else "NO-WRITE",
                         str(n), str(v), str(len(u)), "; ".join(uniq[:6]) + (" (+%d more)" % (len(uniq) - 6) if len(uniq) > 6 else "")]), flush=True)

if __name__ == "__main__":
    demo() if sys.argv[1:] == ["demo"] else main(*sys.argv[1:])
