"""Run a benchmark definition: N measured runs of one scene, one JSON each.

A definition is a Java-properties file; see bench-example.properties.
"""

import argparse
import os
import re
import shlex
import subprocess
import sys

TOOLS = os.path.dirname(os.path.abspath(__file__))
DEFAULT_DIR = os.path.join(os.path.expanduser("~"), "Zomboid", "pzbutter", "bench")
SAVE_RE = re.compile(r"^[^/\\]+/[^/\\]+$")


class DefinitionError(Exception):
    pass


def parse(text):
    d = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line[0] in "#!":
            continue
        cut = min((i for i in (line.find("="), line.find(":")) if i >= 0), default=-1)
        if cut < 0:
            raise DefinitionError("not a key=value line: %r" % line)
        d[line[:cut].strip()] = line[cut + 1:].strip()
    return d


def load(path):
    with open(path, encoding="utf-8") as f:
        return parse(f.read())


def prop_list(d):
    save = d.get("save", "")
    if not save:
        raise DefinitionError("missing key: save")
    if save.split("/")[0] == "Multiplayer":
        raise DefinitionError("multiplayer saves are refused")
    if not SAVE_RE.match(save) or ".." in save:
        raise DefinitionError("save must be MODE/SAVE under Saves, got %r" % save)

    label = d.get("label", "")
    if not label:
        raise DefinitionError("missing key: label")

    try:
        repeats = int(d.get("repeats", "5"))
    except ValueError:
        raise DefinitionError("repeats must be a number")
    if repeats < 5 and d.get("frozen", "false").lower() != "true":
        raise DefinitionError("at least 5 repeats unless frozen=true")

    props = []
    path = d.get("path", "stand")
    kind, _, route = path.partition(":")
    if kind not in ("stand", "walk", "drive", "pan"):
        raise DefinitionError("path must be stand, walk:<route>, drive:<route> or pan:<file>")
    props.append("devScene=" + kind)
    if route:
        props.append("devRoute=" + route)

    settle = d.get("settle", "")
    if settle == "auto":
        props.append("devSceneSettle=auto")
    else:
        props.append("devSceneSettle=fixed")
        props.append("devSceneSettleSec=" + settle if settle else
                     "devSceneSettleSec=" + d.get("warmupSec", "30"))
    props.append("devSceneSec=" + d.get("measureSec", "120"))
    for key, out in (("spawn", "devNewSaveAt"), ("hour", "devHour"),
                     ("weather", "devWeather")):
        if key in d:
            props.append("%s=%s" % (out, d[key]))
    for key, value in sorted(d.items()):
        if key.startswith("set.") and key[4:]:
            props.append("%s=%s" % (key[4:], value))
    return save, label, repeats, props


def commands(path, out_dir):
    d = load(path)
    save, label, repeats, props = prop_list(d)
    result = []
    for n in range(1, repeats + 1):
        run_dir = os.path.join(out_dir, "%s-%d" % (label, n))
        args = ["bash", os.path.join(TOOLS, "run.sh"), "--scene", d.get("scene", "S2"),
                "--list", d.get("list", "full"), "--save", save,
                "--props", " ".join(props), "--out", run_dir]
        result.append((run_dir, shlex.join(args)))
    return d, label, result


def write_json(cmd, out):
    """Runs cmd with its output in a temporary file that becomes out only on success."""
    tmp = out + ".tmp"
    try:
        with open(tmp, "wb") as f:
            subprocess.run(cmd, stdout=f, check=True)
        os.replace(tmp, out)
    finally:
        if os.path.exists(tmp):
            os.remove(tmp)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("definition")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--out", default=DEFAULT_DIR)
    a = ap.parse_args(argv)

    path = a.definition
    if not os.path.exists(path):
        path = os.path.join(DEFAULT_DIR, a.definition + ".properties")
    if not os.path.exists(path):
        raise SystemExit("bench: no definition %s" % a.definition)

    try:
        d, label, runs = commands(path, os.path.abspath(a.out))
    except DefinitionError as e:
        print("bench: %s" % e, file=sys.stderr)
        raise SystemExit(2)

    for run_dir, cmd in runs:
        print(cmd)
        if a.dry_run:
            continue
        proc = subprocess.run(cmd, shell=True, capture_output=True, text=True)
        match = re.search(r"run complete: (.+)", proc.stdout)
        if proc.returncode != 0 or not match:
            print(proc.stdout[-2000:], file=sys.stderr)
            print(proc.stderr[-2000:], file=sys.stderr)
            raise SystemExit("bench: run failed: %s" % run_dir)
        run_dir = match.group(1).strip()
        out = run_dir + ".json"
        json_cmd = [sys.executable, os.path.join(TOOLS, "benchjson.py"), run_dir,
                    "--label", label, "--definition", path]
        write_json(json_cmd, out)


if __name__ == "__main__":
    main()
