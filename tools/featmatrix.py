"""Feature checklist (featmatrix.tsv): loader and validator. Run `python3 tools/featmatrix.py` to validate."""
import csv
import os
import re
import sys

COLUMNS = ["id", "kind", "keys_on", "parents", "class", "scenes", "list", "save", "pzo", "notes", "unit"]
KINDS = {"perf", "fix", "diag", "ux", "platform", "mod"}
SCENES = {"S2", "S3", "S4", "S5", "S6", "S8", "S9", "S10", "S12"}
SKIP = {"enabled", "defaultsRev"}


def load(path):
    with open(path, newline="") as f:
        lines = [l for l in f if l.strip() and not l.startswith("#")]
    rows = list(csv.DictReader(lines, delimiter="\t", fieldnames=COLUMNS))
    return rows[1:] if rows and rows[0]["id"] == "id" else rows


def java_keys(path):
    return re.findall(r'r\.key\("(\w+)"', open(path).read())


def shipped_mods(mod_dir):
    out = set()
    uns = set()
    p = os.path.join(mod_dir, "UNSHIPPED")
    if os.path.exists(p):
        uns = {l.strip() for l in open(p) if l.strip() and not l.startswith("#")}
    for d in sorted(os.listdir(mod_dir)):
        if d.startswith("PZButter_") and d not in uns and os.path.isdir(os.path.join(mod_dir, d)):
            out.add(d)
    # Butter Smooth Mods modules: one lua file per module, named after the target
    mods_lua = os.path.join(mod_dir, "PZButter_Mods", "42", "media", "lua")
    for sub in ("client", "shared"):
        d = os.path.join(mods_lua, sub, "PZButter_Mods")
        if os.path.isdir(d):
            for f in os.listdir(d):
                n = f[:-4]
                if f.endswith(".lua") and n not in ("ki5names", "ki5table"):
                    out.add("mods:" + n)
    return sorted(out)


def subkeys(row):
    m = re.search(r"sub-keys: ([\w ]+?)(?:;|$)", row.get("notes", ""))
    return m.group(1).split() if m else []


def meta_units(path):
    """key -> seed unit id, from the META table's unit= tokens."""
    return {m.group(1): m.group(2) for m in re.finditer(r"^(\w+) [A-Z]+ [A-Z]+.*?\bunit=(\w+)", open(path).read(), re.M)}


def keys_of(s):
    return [t.split("=")[0] for t in s.split()]


def validate(rows, keys_java, shipped, units=None):
    errs = []
    for r in rows:
        u = (r.get("unit") or "").strip()
        if units is not None and u != units.get(r["id"], u) and r["id"] in units:
            errs.append(f"unit differs from Keys for {r['id']}: {u!r} vs {units[r['id']]!r}")
    ids = [r["id"] for r in rows]
    for i in sorted({i for i in ids if ids.count(i) > 1}):
        errs.append(f"id duplicate: {i}")
    listed = {}
    for r in rows:
        for k in [r["id"]] + subkeys(r):
            listed.setdefault(k, set()).add(r["id"])
    for k in keys_java:
        if k in SKIP or k.startswith("dev"):
            continue
        n = len(listed.get(k, []))
        if n == 0:
            errs.append(f"key not listed: {k}")
        elif n > 1:
            errs.append(f"key listed {n} times: {k}")
    ids_set = set(ids)
    for m in shipped:
        pre = m if m.startswith("mods:") else "mod:" + m
        if pre not in ids_set:
            errs.append(f"mod without row: {pre}")
    for r in rows:
        s = r["scenes"]
        if s.startswith("GAP:"):
            if not s[4:].strip():
                errs.append(f"scenes GAP without reason: {r['id']}")
        else:
            parts = [p for p in s.split(",") if p]
            if not parts or not set(parts) <= SCENES:
                errs.append(f"scenes invalid for {r['id']}: {s!r}")
        if r["kind"] not in KINDS:
            errs.append(f"kind invalid for {r['id']}: {r['kind']}")
        for k in keys_of(r["parents"]):
            if k not in listed and k not in keys_java:
                errs.append(f"parent unknown for {r['id']}: {k}")
    return errs


if __name__ == "__main__":
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    rows = load(os.path.join(root, "tools", "featmatrix.tsv"))
    e = validate(rows, java_keys(os.path.join(root, "src", "pzbutter", "Keys.java")), shipped_mods(os.path.join(root, "mod")), meta_units(os.path.join(root, "src", "pzbutter", "Keys.java")))
    print("\n".join(e) or f"ok: {len(rows)} rows")
    sys.exit(1 if e else 0)
