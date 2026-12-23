#!/usr/bin/env python3
"""Test Setup: put test files in place of the user's game files, and always get the user's files back.

  swap.py begin --by NAME --owner PID [--merge DIR] PATH...   save the originals; only then may the caller change them
  swap.py end --owner PID                                     put everything that script saved back
  swap.py reset PATH...                                       put PATH back but stay swapped (a queue, between two rows)
  swap.py recover [PATH...]                                   put back what killed scripts left behind (safe to run at any time);
                                                              with PATH also fail while a script has it swapped

PATH is a file, a folder or a quoted pattern ("$Z/mods/PZButter*"). It comes back exactly: what the test added there is removed.
--merge DIR puts the saved files back and leaves new ones (Lua/: the game and the profiler write there during a run).

Swaps nest: a queue swaps the mods, run.sh inside it the mod list. `begin` first recovers what a killed script left (its process is
gone), newest swap first, so a test file is never saved as the user's own. Every restore is compared byte for byte and tried twice.
A restore that fails prints RESTORE FAILED with the files and the repair command, exits 1 and keeps its backup.

Everything is under <profile>/pzbutter-swaps/NNNNNN-name/ (profile: $Z, else ~/Zomboid): record.json while swapped, finished.json
after. The backups of the 2 newest swaps made outside any other are kept. A file that changed after its script was killed is moved
to replaced/ in there before the original comes back; that folder is never deleted.
"""
import argparse
import contextlib
import fcntl
import filecmp
import fnmatch
import glob
import json
import os
import re
import shutil
import subprocess
import sys
import time

KEEP = 2
WAIT_S = 60   # how long `end` waits for a script inside this one that is still putting its files back
RETRY_S = 2
MERGE_SKIP = ("*_qa_*", "modprofile.*")   # modprofile.*: the run's own profiler export, collected after the restore
OLD_POINTER = "pzbutter-pending-restore"  # run.sh of older checkouts: a file that names its backup folder
REPAIR = "python3 %s recover" % os.path.abspath(__file__)


class SwapError(Exception):
    pass


def profile():
    return os.path.realpath(os.environ.get("Z") or os.path.expanduser("~/Zomboid"))


def root():
    return os.path.join(profile(), "pzbutter-swaps")


def say(text):
    print("[swap] " + text, flush=True)


# --- processes ---------------------------------------------------------------------------------------------------------

def identity(pid):
    """Names one process for good: a pid is used again after a while, and after a restart of the machine."""
    try:
        with open("/proc/%d/stat" % pid) as f:
            fields = f.read().rsplit(")", 1)[1].split()
        with open("/proc/sys/kernel/random/boot_id") as f:
            boot = f.read().strip()
    except OSError:
        return None
    return None if fields[0] in "ZX" else "%s:%d:%s" % (boot, pid, fields[19])


def alive(rec):
    return "pid" in rec and identity(rec["pid"]) == rec["owner"]


def game_running():
    return any(subprocess.run(["pgrep", *a], stdout=subprocess.DEVNULL).returncode == 0
               for a in (["-x", "ProjectZomboid6"], ["-f", r"^S:.*ProjectZomboid64\.exe"]))


# --- files -------------------------------------------------------------------------------------------------------------

def norm(path):
    if "*" in path:
        return os.path.join(os.path.realpath(os.path.dirname(path)), os.path.basename(path))
    return os.path.realpath(path)


def matches(path):
    if "*" in path:
        return sorted(glob.glob(path))
    return [path] if os.path.lexists(path) else []


def is_dir(p):
    return os.path.isdir(p) and not os.path.islink(p)


def same(a, b):
    if not (os.path.lexists(a) and os.path.lexists(b)) or is_dir(a) != is_dir(b) or os.path.islink(a) != os.path.islink(b):
        return False
    if os.path.islink(a):
        return os.readlink(a) == os.readlink(b)
    if is_dir(a):
        names = sorted(os.listdir(a))
        return names == sorted(os.listdir(b)) and all(same(os.path.join(a, n), os.path.join(b, n)) for n in names)
    return filecmp.cmp(a, b, shallow=False)


def remove(p):
    if is_dir(p):
        shutil.rmtree(p)
    elif os.path.lexists(p):
        os.remove(p)


def copy(src, dst):
    """All or nothing for a file: a kill halfway never leaves half a file at dst."""
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    if is_dir(src):
        shutil.copytree(src, dst, symlinks=True)
        return
    tmp = dst + ".swap-tmp"
    remove(tmp)
    shutil.copy2(src, tmp, follow_symlinks=False)
    os.replace(tmp, dst)


def merge_files(top):
    """The files below top that a merge covers, as relative paths."""
    def skip(n):
        return any(fnmatch.fnmatch(n, p) for p in MERGE_SKIP)
    for base, dirs, files in os.walk(top):
        dirs[:] = [d for d in dirs if not skip(d)]
        for f in files:
            if not skip(f):
                yield os.path.relpath(os.path.join(base, f), top)


# --- records -----------------------------------------------------------------------------------------------------------

@contextlib.contextmanager
def locked():
    os.makedirs(root(), exist_ok=True)
    with open(os.path.join(root(), "lock"), "w") as f:
        fcntl.flock(f, fcntl.LOCK_EX)
        yield


def folders():
    """Every swap folder, newest first."""
    if not os.path.isdir(root()):
        return []
    return [os.path.join(root(), n) for n in sorted(os.listdir(root()), reverse=True) if re.match(r"\d{6}-", n)]


def load(name):
    out = []
    for folder in folders():
        try:
            with open(os.path.join(folder, name)) as f:
                out.append(dict(json.load(f), dir=folder))
        except FileNotFoundError:
            pass
    return out


def old_run():
    """What a run.sh of an older checkout has swapped, as a list of no or one record (it does not say which process it is)."""
    pointer = os.path.join(profile(), OLD_POINTER)
    try:
        with open(pointer) as f:
            bak = f.read().strip()
    except FileNotFoundError:
        return []
    if not os.path.isfile(os.path.join(bak, "done")):
        raise SwapError("RESTORE FAILED: %s names %s, which holds no complete backup. Check the files by hand, then delete %s"
                        % (pointer, bak, pointer))
    places = {n: os.path.join(profile(), n) for n in ("options.ini", "PZButter.properties", "latestSave.ini", "Lua")}
    places["default.txt"] = os.path.join(profile(), "mods/default.txt")
    if os.path.exists(os.path.join(bak, "ProjectZomboid64.json")):
        import pzdir
        places["ProjectZomboid64.json"] = os.path.join(os.environ.get("PZ_DIR") or pzdir.game(), "ProjectZomboid64.json")
    items = []
    for name, path in places.items():
        there = os.path.exists(os.path.join(bak, name))
        if there or os.path.exists(os.path.join(bak, ".absent." + name)):
            items.append({"path": norm(path), "merge": name == "Lua", "saved": [[norm(path), name]] if there else []})
    return [{"by": "run.sh of an older checkout", "dir": bak, "pointer": pointer, "items": items}]


def open_swaps():
    """The swaps whose files are not back yet, newest first. An old run.sh is the newest: every `begin` clears its leftovers first."""
    return old_run() + load("record.json")


def covers(rec, path):
    return any(path == i["path"] or path.startswith(i["path"] + os.sep) or "*" in i["path"] and fnmatch.fnmatch(path, i["path"])
               for i in rec["items"])


def overlap(a, b):
    return any(covers(a, i["path"]) for i in b["items"]) or any(covers(b, i["path"]) for i in a["items"])


def holder(path):
    """The newest swap of a running script that covers path, or None."""
    return next((r for r in open_swaps() if alive(r) and covers(r, norm(path))), None)


# --- putting files back --------------------------------------------------------------------------------------------------

def set_aside(rec, path):
    to = os.path.join(rec["dir"], "replaced", os.path.basename(path))
    os.makedirs(os.path.dirname(to), exist_ok=True)
    n = 1
    while os.path.lexists(to):
        n += 1
        to = os.path.join(rec["dir"], "replaced", "%s.%d" % (os.path.basename(path), n))
    shutil.move(path, to)
    say("%s had changed; that version is now %s" % (path, to))


def put_back(rec, item, aside=False):
    """aside: the script was killed, so the user may have changed the file since. Keep that version."""
    pairs = [(live, os.path.join(rec["dir"], b)) for live, b in item["saved"]]
    extras = []
    if item["merge"]:
        pairs = [(os.path.join(live, f), os.path.join(b, f)) for live, b in pairs for f in merge_files(b)]
    else:
        extras = [p for p in matches(item["path"]) if p not in [live for live, _ in pairs]]
    for p in extras:
        if aside:
            set_aside(rec, p)
        else:
            remove(p)
    for live, saved in pairs:
        if same(live, saved):
            continue
        if aside and os.path.lexists(live):
            set_aside(rec, live)
        elif is_dir(live) or is_dir(saved):
            remove(live)
        copy(saved, live)
    wrong = [live for live, saved in pairs if not same(live, saved)] + [p for p in extras if os.path.lexists(p)]
    if wrong:
        raise OSError("not the same as the backup: " + ", ".join(wrong))


def restore(rec, aside=False):
    """Every item back and compared, tried twice; or SwapError, with the record and its backup kept."""
    left = [(i, None) for i in rec["items"]]
    for attempt in range(2):
        if attempt:
            time.sleep(RETRY_S)
        failed = []
        for item, _ in left:
            try:
                put_back(rec, item, aside)
            except (OSError, shutil.Error) as e:
                failed.append((item, e))
        left = failed
        if not left:
            break
    if left:
        raise SwapError("RESTORE FAILED (%s): %s | backup: %s | repair: %s"
                        % (rec["by"], "; ".join("%s: %s" % (i["path"], e) for i, e in left), rec["dir"], REPAIR))
    if "pointer" in rec:
        os.remove(rec["pointer"])
        return
    os.replace(os.path.join(rec["dir"], "record.json"), os.path.join(rec["dir"], "finished.json"))
    done = load("finished.json")
    keep = [r["dir"] for r in done if r["outer"]][:KEEP]
    for r in done:
        if r["dir"] not in keep:
            shutil.rmtree(os.path.join(r["dir"], "files"), ignore_errors=True)
            if not os.path.isdir(os.path.join(r["dir"], "replaced")):
                shutil.rmtree(r["dir"], ignore_errors=True)


def recover_locked():
    """Put back what killed scripts left, newest first. One under a running script's swap of the same files waits for that script."""
    standing, dead = [], []
    for r in open_swaps():
        (standing if alive(r) or any(overlap(r, s) for s in standing) else dead).append(r)
    if dead and game_running():
        raise SwapError("RESTORE FAILED (%s): it was killed and the game still runs with its files | repair: close the game, then %s"
                        % (dead[0]["by"], REPAIR))
    for r in dead:
        say("%s was killed before it put your files back; restoring from %s" % (r["by"], r["dir"]))
        restore(r, aside=True)
    return len(dead)


# --- the interface ------------------------------------------------------------------------------------------------------

def recover(paths=()):
    with locked():
        n = recover_locked()
        for p in paths:
            r = next((r for r in open_swaps() if covers(r, norm(p))), None)
            if r:
                raise SwapError("%s (process %d) has %s swapped; wait until it ends" % (r["by"], r["pid"], p))
    return n


def begin(by, paths, merge=(), owner=None):
    owner = owner or os.getpid()
    who = identity(owner)
    if not who:
        raise SwapError("no process %s to own this swap" % owner)
    with locked():
        recover_locked()
        for f in folders():   # a begin that was killed while it copied: nothing had been changed yet
            if not any(os.path.exists(os.path.join(f, n)) for n in ("record.json", "finished.json")):
                shutil.rmtree(f)
        number = int(os.path.basename(folders()[0])[:6]) + 1 if folders() else 1
        folder = os.path.join(root(), "%06d-%s" % (number, re.sub(r"[^A-Za-z0-9_.-]", "_", by)))
        rec = {"by": by, "pid": owner, "owner": who, "outer": not open_swaps(), "items": []}
        os.makedirs(os.path.join(folder, "files"))
        for path, merged in [(norm(p), False) for p in paths] + [(norm(p), True) for p in merge]:
            item = {"path": path, "merge": merged, "saved": []}
            for live in matches(path):
                name = "files/%d/%s" % (len(rec["items"]), os.path.basename(live))
                to = os.path.join(folder, name)
                if merged:
                    os.makedirs(to)
                    for f in merge_files(live):
                        copy(os.path.join(live, f), os.path.join(to, f))
                else:
                    copy(live, to)
                    if not same(live, to):
                        raise SwapError("the backup of %s is not the same as the file" % live)
                item["saved"].append([live, name])
            rec["items"].append(item)
        record = os.path.join(folder, "record.json")
        with open(record + ".tmp", "w") as f:
            json.dump(rec, f, indent=1)
        os.replace(record + ".tmp", record)   # last: from here on the originals are safe and the caller may write
    return folder


def end(owner=None, by=None):
    """Put back every swap of this owner and/or name, newest first. Nothing swapped is a success, so it can run twice."""
    deadline = time.time() + WAIT_S
    while True:
        with locked():
            swaps = open_swaps()
            mine = next((r for r in swaps if (owner is None or r.get("pid") == owner) and (by is None or r["by"] == by)), None)
            if not mine:
                return
            # a newer swap of the same files goes first: its script was killed, or it still runs and is about to put them back
            inner = next((r for r in swaps[:swaps.index(mine)] if overlap(r, mine)), None)
            if not inner or not alive(inner) and ("pid" in inner or time.time() >= deadline):
                restore(inner or mine, aside=bool(inner))
                continue
        if time.time() >= deadline:
            raise SwapError("RESTORE FAILED (%s): %s (process %d) still has the same files swapped | repair: when it has ended, %s"
                            % (mine["by"], inner["by"], inner["pid"], REPAIR))
        time.sleep(0.5)


def reset(paths):
    """The user's version of these paths again while they stay swapped. False when no running script has one of them swapped."""
    ok = True
    with locked():
        for p in paths:
            r, p = holder(p), norm(p)
            if not r:
                ok = False
                continue
            item = next((i for i in r["items"] if i["path"] == p), None)
            if not item:   # below a swapped folder: only that file or folder
                saved = [[p, b + p[len(live):]] for i in r["items"] for live, b in i["saved"] if p.startswith(live + os.sep)]
                item = {"path": p, "merge": False, "saved": [s for s in saved if os.path.lexists(os.path.join(r["dir"], s[1]))]}
            put_back(r, item)
    return ok


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    b = sub.add_parser("begin")
    b.add_argument("--by", required=True)
    b.add_argument("--owner", type=int, required=True)
    b.add_argument("--merge", action="append", default=[])
    b.add_argument("path", nargs="*")
    sub.add_parser("end").add_argument("--owner", type=int, required=True)
    sub.add_parser("reset").add_argument("path", nargs="+")
    sub.add_parser("recover").add_argument("path", nargs="*")
    a = ap.parse_args(argv)
    try:
        if a.cmd == "begin":
            say("your files are saved in " + begin(a.by, a.path, a.merge, a.owner))
        elif a.cmd == "end":
            end(a.owner)
        elif a.cmd == "reset":
            if not reset(a.path):
                raise SwapError("no running script has this swapped: " + " ".join(a.path))
        else:
            n = recover(a.path)
            say("restored what %d killed script(s) left" % n if n else "nothing to restore")
    except (SwapError, OSError) as e:
        print("[swap] %s" % e, file=sys.stderr, flush=True)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
