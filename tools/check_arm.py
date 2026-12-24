#!/usr/bin/env python3
"""How guards are switched on (src/pzbutter/Guard.java). Fails when
- `X.on = Settings.flag("k")` is written for a guard that is named k: that is X.arm()
- a held guard (`new Guard`) is switched on nowhere: its feature never runs, or its failures never switch anything off
- a `Guard.auto` is also switched on by hand: it reads its own key
- an init does nothing but arm guards: that is Guard.auto, without the init and its row in Features."""
import glob
import os
import re
import sys

# their guards are switched on by hand for a reason, though the init only arms
ARM_ONLY_OK = {
    "ModScanPatches.init": "premain arms them first (ZbTransform), before the settings are final; this reads them again",
    "ShaderEdits.init": "their trip action takes the edited shader back, and the shader cache sets them too",
}
# they count failures only: the code asks the settings (or the active mod) itself and never reads their switch
COUNT_ONLY = {"HostLaunch.guard", "MpClient.guard", "MpClient.refillGuard", "NetStats.guard", "ServerFixes.sendGuard",
              "Targets.guard", "ThirdPartyPatches.guard"}
DECL = re.compile(r'\bGuard\s+(\w+)\s*=\s*(new (?:pzbutter\.)?Guard|(?:pzbutter\.)?Guard\.auto)\(\s*("([^"]+)")?')
SET = re.compile(r'(?:\b(\w+)\.)?\b(\w+)\.(?:arm\(\)|on\s*=(?!=)(?!\s*false\b))')
FLAG = re.compile(r'\b((?:\w+\.)?)(\w+)\.on *= *Settings\.flag\("(\w+)"\)')
INIT = re.compile(r'\bstatic (?:synchronized )?void (init\w*)\(\)\s*\{\s*((?:(?:\w+\.)*\w+\.arm\(\);\s*)+)\}')


def check(texts):
    """texts: class name -> source. Returns (problems, kept `.on = Settings.flag` lines)."""
    code = {c: re.sub(r'(?m)//.*$|^\s*/?\*.*$', '', t) for c, t in texts.items()}
    decl = {(c, m[1]): (m[2].replace("pzbutter.", ""), m[4]) for c, t in code.items() for m in DECL.finditer(t)}
    bad, kept, on = [], 0, set()
    for c, t in code.items():
        for m in SET.finditer(t):
            on.add((m[1] or c, m[2]))
        for m in FLAG.finditer(t):
            owner = m[1][:-1] or c
            if decl.get((owner, m[2]), (None, None))[1] == m[3]:
                bad.append('%s: %s%s.on = Settings.flag("%s") -> use arm()' % (c, m[1], m[2], m[3]))
            else:
                kept += 1
        for m in INIT.finditer(t):
            if "%s.%s" % (c, m[1]) not in ARM_ONLY_OK:
                bad.append("%s.%s only arms guards -> Guard.auto, and no row in Features" % (c, m[1]))
    for (c, g), (how, key) in sorted(decl.items()):
        if how == "new Guard" and (c, g) not in on and "%s.%s" % (c, g) not in COUNT_ONLY:
            bad.append("%s.%s (%s) is held and nothing switches it on" % (c, g, key))
        if how == "Guard.auto" and (c, g) in on:
            bad.append("%s.%s (%s) is Guard.auto and is switched on by hand too" % (c, g, key))
    return bad, kept


def selftest():
    def n(**t): return len(check(t)[0])
    assert n(A='Guard g = Guard.auto("k");') == 0
    assert n(A='Guard g = new Guard("k");') == 1
    assert n(A='pzbutter.Guard g = new pzbutter.Guard("k");') == 1
    assert n(A='Guard g = new Guard("k"); void x() { g.on = false; }') == 1
    assert n(A='Guard g = new Guard("k");', B='void x() { A.g.on = ready(); }') == 0
    assert n(A='Guard g = Guard.auto("k"); void x() { g.arm(); }') == 1
    assert n(A='Guard g = new Guard("k"); static void init() { g.arm(); }') == 1
    assert n(A='Guard g = new Guard("k"); static void init() { prepare(); g.arm(); }') == 0
    assert n(A='Guard g = new Guard("k"); void x() { g.on = Settings.flag("k"); }') == 1


if __name__ == "__main__":
    selftest()
    here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    files = glob.glob(os.path.join(here, "src", "pzbutter", "**", "*.java"), recursive=True)
    problems, kept = check({os.path.basename(f)[:-5]: open(f).read() for f in files})
    print("\n".join(problems))
    print("arm check: %d `.on = Settings.flag` lines kept (guard name differs from the key), %d to fix" % (kept, len(problems)))
    sys.exit(1 if problems else 0)
