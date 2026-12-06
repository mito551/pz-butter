#!/usr/bin/env python3
"""Regenerate the key tables of SETTINGS.md from src/pzbutter/Keys.java (Plan 38 T8).

Everything between <!-- keys:begin --> and <!-- keys:end --> is replaced; the prose around it is kept.
Usage: doc_row.py [--check]   (--check: exit 1 when SETTINGS.md is not current, write nothing)"""
import os
import re
import sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
BEGIN, END = "<!-- keys:begin -->", "<!-- keys:end -->"
GROUPS = "TOP FRAME SYSTEM BOOT LUA UI RENDER ENTITIES SOUND WORLD ENGINE SERVER MODS DIAG DEV".split()


def keys(java):
    """([(id, type, default, doc, group, kind, needs)] in declaration order with the group switches, {GROUP: title})."""
    meta = {}
    for line in re.search(r'String META = """\n(.*?)""";', java, re.S).group(1).splitlines():
        p = line.split()
        if p:
            needs = next((x[6:].split(",") for x in p if x.startswith("needs=")), [])
            role = next((x[5:] for x in p if x.startswith("role=")), "top")
            meta[p[0]] = (p[1], p[2], needs, role)
    titles = dict(re.findall(r'case (\w+) -> "([^"]+)";', java.split("static String groupTitle", 1)[1].split("\n    }", 1)[0]))
    out = []
    for m in re.finditer(r'r\.key\("(\w+)",\s*(\w+),\s*"([^"]*)",\s*\w+,\s*\w+,\s*((?:"(?:[^"\\]|\\.)*"\s*\+?\s*)+)\)', java):
        n, t, d, doc = m.group(1), m.group(2), m.group(3), m.group(4)
        text = "".join(re.findall(r'"((?:[^"\\]|\\.)*)"', doc)).replace("\\n", " ").replace('\\"', '"')
        text = re.sub(r"^" + n + r":\s*", "", text)
        out.append((n, t, d, text) + meta[n])
    # the group switches are declared in a loop right after defaultsRev
    switches = [(g.lower() + "Features", "FLAG", "true", f"{titles[g]}. false: every setting of this group acts as in the unmodded game.",
                 "TOP", "TOP", [], "top") for g in GROUPS[1:13]]
    # the unit switches (Unit.java), declared in a loop before frameLog; luaBudget is declared on its own
    units = open(os.path.join(ROOT, "src", "pzbutter", "Unit.java")).read()
    for seed, key, title in re.findall(r'\(\s*"(\w+)",\s*(?:"(\w+)",\s*)?"([^"]+)"\)', units):
        key = key or seed
        if key == "luaBudget":
            continue
        g, kd, nd, rl = meta[key]
        switches.append((key, "FLAG", "true", f"unit switch for {title}. false: every part of this unit acts as in the unmodded game.", g, kd, nd, rl))
    i = next(i for i, k in enumerate(out) if k[0] == "defaultsRev") + 1
    return out[:i] + switches + out[i:], titles


def visible(k):
    return k[7] not in ("part", "param", "fix") and (k[5] == "TOP" or (k[5] == "TRADEOFF" and not k[6]))


def cell(s):
    return s.replace("|", "\\|")


def tables(java):
    ks, titles = keys(java)
    b = ["## The file", "",
         "`PZButter.properties` holds the master switch, one switch per group, the trade-offs you may want to choose one by one, "
         "and one `overrides` line for every other setting: `+id` (on), `-id` (off) or `id=value`, separated by spaces. "
         "A group switch set to `false` puts every setting of its group back to the game's own behaviour, whatever `overrides` says. "
         "A line for an id that no longer exists is dropped when the game starts.", "",
         "| Key | Default | What it does |", "|---|---|---|"]
    for g in GROUPS:
        for k in ks:
            if k[4] == g and visible(k) and (g == "TOP" or k[5] == "TRADEOFF"):
                b.append(f"| `{k[0]}` | `{k[2]}` | {cell(k[3])} |")
    b += ["", "## Every setting, by group", "",
          "Kind: speedup (only cost changes), trade-off (you could notice something besides speed), diagnostic (logs and files only), "
          "dev (developer tools). Default `always on`: a fix, applied whatever the file says. Where: `line` = its own line in the file, `overrides` = set it in the overrides line, `its unit` = follows the unit's switch, `fixed` = not settable (a line for it is dropped).", ""]
    for g in GROUPS[1:]:
        rows = [k for k in ks if k[4] == g]
        if not rows:
            continue
        sw = f" (switch: `{g.lower()}Features`)" if g not in ("DIAG", "DEV") else ""
        b += [f"### {titles[g]}{sw}", "", "| Id | Kind | Default | Where | What it does |", "|---|---|---|---|---|"]
        for k in rows:
            where = "line" if visible(k) else {"part": "its unit", "param": "fixed", "fix": "fixed"}.get(k[7], "overrides")
            default = "always on" if k[7] == "fix" else f"`{k[2]}`"
            b.append(f"| `{k[0]}` | {k[5].lower()} | {default} | {where} | {cell(k[3])} |")
        b.append("")
    return "\n".join(b).rstrip("\n") + "\n"


def render(md, java):
    if BEGIN not in md:
        raise SystemExit("SETTINGS.md has no " + BEGIN + " marker")
    head, rest = md.split(BEGIN, 1)
    return head + BEGIN + "\n" + tables(java) + END + rest.split(END, 1)[1]


def main():
    java = open(os.path.join(ROOT, "src/pzbutter/Keys.java")).read()
    path = os.path.join(ROOT, "SETTINGS.md")
    md = open(path).read()
    new = render(md, java)
    if "--check" in sys.argv:
        sys.exit(0 if new == md else 1)
    if new != md:
        open(path, "w").write(new)


if __name__ == "__main__":
    main()
