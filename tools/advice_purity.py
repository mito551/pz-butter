#!/usr/bin/env python3
"""advice_purity: per ZombieBuddy advice method, can it run off the game thread? (C-262 step 2, read-only analysis)

  advice_purity.py JAR [JAR...]            one TSV line per OnEnter/OnExit method

Columns: jar, target class.method, enter|exit, verdict, game-field writes, game-setter calls, own-state writes, game calls, mutates, size, why.

verdict:
  mutates     the advice changes what the game sees: a parameter with readOnly=false, or an OnEnter that returns a value
              (skip / replace). Cannot run later or elsewhere: its result is the game's next input.
  game-write  putfield/putstatic on a game class, or a call to a game method named set*/add*/remove*/put*/clear*/reset*: not provably pure.
  own-state   no game writes, but it writes this mod's own fields: it can move to a worker only if that state is thread-safe and the
              render step reads the value one frame later (the mod must tolerate the lag).
  opaque      reflection / invokedynamic / method handles reached: not provable.\n  observer    reads game values and writes nothing: it could run anywhere, but then it has no effect either; listed to find dead weight.
Reads class files only (javap). Calls into the mod's own classes are followed (cap 400 methods); calls into the game and the JDK are not, so the\nverdict is a bytecode heuristic and not a proof. `opaque` = reflection or method handles reached, treated as not provable.
"""
import re
import subprocess
import sys
import zipfile

import os
JP = os.path.join(os.environ.get("JDK", "/usr/lib/jvm/java-25-openjdk"), "bin", "javap")
GAME_WRITE_FIELD = re.compile(r"(putfield|putstatic)\s+#\d+\s+// Field (zombie/[^:]+)")
SETTER = re.compile(r"invoke\w+\s+#\d+\s+// (?:Interface)?Method (zombie/[^.]+)\.(set|add|remove|put|clear|reset|update)\w*:")
GAME_CALL = re.compile(r"invoke\w+\s+#\d+\s+// (?:Interface)?Method zombie/")
OWN_WRITE = re.compile(r"(putfield|putstatic)\s+#\d+\s+// Field (?!zombie/|java/|org/|me/zed_0xff)")


def patch_classes(jar):
    with zipfile.ZipFile(jar) as z:
        return [n[:-6].replace("/", ".") for n in z.namelist() if n.endswith(".class") and b"zombie_buddy/Patch" in z.read(n)]


CALL = re.compile(r"invoke\w+\s+#\d+\s+// (?:Interface)?Method ([^.]+)\.([^:]+):(\S+)")
OPAQUE = re.compile(r"invokedynamic|java/lang/reflect/|java/lang/invoke/MethodHandle|Class\.forName")


def method_table(jar):
    """(class, name, desc) -> metrics, for every method of every class in the jar."""
    with zipfile.ZipFile(jar) as z:
        names = [n[:-6].replace("/", ".") for n in z.namelist() if n.endswith(".class") and not n.startswith("META-INF")]
    table, advice = {}, []
    for k in range(0, len(names), 150):
        out = subprocess.run([JP, "-v", "-p", "-c", "-cp", jar] + names[k:k + 150], capture_output=True, text=True).stdout
        for block in re.split(r"(?m)^Classfile ", out)[1:]:
            this = re.search(r"this_class: #\d+\s+// (\S+)", block)
            this = this[1] if this else "?"
            cm = re.search(r'className="([^"]+)"', block)
            mm = re.search(r'methodName="([^"]+)"', block)
            target = (cm[1] if cm else "?") + "." + (mm[1] if mm else "*")
            starts = [x.start() for x in re.finditer(r"(?m)^  \S[^\n]*(?:\([^\n]*\)[^\n]*|\{\});\n    descriptor:", block)]
            for q, st in enumerate(starts):   # one method per slice: the first block of a class also holds its constant pool
                m = block[st:starts[q + 1] if q + 1 < len(starts) else len(block)]
                if "descriptor:" not in m or "Code:" not in m:
                    continue
                head = m.split("Code:")[0]
                nm = re.search(r"([\w$<>]+)\(", head)
                desc = re.search(r"descriptor: (\S+)", head)
                if not nm or not desc:
                    continue
                body = m[m.index("Code:"):]
                rec = dict(gf=len(GAME_WRITE_FIELD.findall(body)), gs=len(SETTER.findall(body)), ow=len(OWN_WRITE.findall(body)),
                           gc=len(GAME_CALL.findall(body)), size=len(re.findall(r"(?m)^\s+\d+: ", body)), opaque=bool(OPAQUE.search(body)),
                           calls={(c[0], c[1], c[2]) for c in CALL.findall(body)}, head=m)
                key = (this, nm[1], desc[1])
                table[key] = rec
                ph = re.search(r"(?m)^\s+me\.zed_0xff\.zombie_buddy\.Patch\$(OnEnter|OnExit)", m)   # javap prints annotations before or after Code: depending on the compiler
                if ph and cm is not None:
                    advice.append((key, target, ph[1][2:].lower()))
    return table, advice


def closure(table, key, cap=400):
    """The advice method plus every method of the jar it reaches (the mod's own helpers); the totals over that set."""
    seen, todo = set(), [key]
    tot = dict(gf=0, gs=0, ow=0, gc=0, size=0, opaque=False)
    while todo and len(seen) < cap:
        k = todo.pop()
        if k in seen or k not in table:
            continue
        seen.add(k)
        r = table[k]
        for f in ("gf", "gs", "ow", "gc", "size"):
            tot[f] += r[f]
        tot["opaque"] |= r["opaque"]
        todo.extend(r["calls"])
    tot["methods"] = len(seen)
    return tot


def analyse(jar):
    table, advice = method_table(jar)
    rows = []
    for key, target, phase in advice:
        r = table[key]
        t = closure(table, key)
        ret = key[2].rsplit(")", 1)[1]
        mutates = "readOnly=false" in r["head"] or (phase == "enter" and ret != "V")
        if mutates:
            verdict, why = "mutates", "readOnly=false" if "readOnly=false" in r["head"] else "OnEnter returns " + ret
        elif t["gf"] or t["gs"]:
            verdict, why = "game-write", f"{t['gf']} field writes, {t['gs']} setter calls"
        elif t["opaque"]:
            verdict, why = "opaque", "reflection / invokedynamic / method handles in the reached code"
        elif t["ow"]:
            verdict, why = "own-state", f"{t['ow']} writes to the mod's own fields"
        else:
            verdict, why = "observer", "reads only"
        rows.append((os.path.basename(jar), target, phase, verdict, str(t["gf"]), str(t["gs"]), str(t["ow"]), str(t["gc"]), str(mutates),
                     f"{t['size']} in {t['methods']} methods", why))
    return rows


if __name__ == "__main__":
    for jar in sys.argv[1:]:
        for r in analyse(jar):
            print("\t".join(r))
