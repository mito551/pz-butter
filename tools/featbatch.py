"""featbatch: shared-baseline feature batches through tools/run.sh (feature-testing plan, Task 3).

    python3 tools/featbatch.py --scene S3 --list bare --save Sandbox/pzb-test-bare --ids a,b,c [--fps uncapped|120|vsync] [--json out.json] [--dry-run]
    python3 tools/featbatch.py --calibrate --scene S3 --runs 6 --save Sandbox/pzb-test-bare

Each block of up to 5 features runs B f1..f5 B f5..f1 B f1..f5 B (4 baselines, 3 runs per feature); one json is written after
every run and a rerun resumes. Every arm starts from the all-off props, then the row's parents, then its keys_on.
"""
import argparse
import json
import math
import os
import re
import shlex
import statistics
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ab
import featmatrix
import frames

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
KEYS_JAVA = os.path.join(ROOT, "src", "pzbutter", "Keys.java")
RUN_SH = os.path.join(HERE, "run.sh")
# every run: settle, clear noon (S8 overrides both), a patch table in the console to tell a missing patch from no gain
COMMON = "devSceneSettleSec=20 devWeather=off devHour=12 patchTable=true defaultsRev=99"  # 99: no one-time default resets (they dropped zombieAnimDistantSkip/zombieBoneSkipOffscreen from the run props)
SCENE_OVERRIDES = {"S8": "devWeather=storm devHour=22"}
HIGHER = {"fps", "low1_fps"}
METRICS = ["fps", "p99", "p99_9", "low1_fps", "cpu_ms", "step_ms", "boot_s", "load_s"]
# NUM keys whose default is not stock: the all-off arm sets stock
NUM_STOCK = "gpuMaxFrames=0 fileThreads=0 fileInflight=0 textureBufferMb=0"


def plan_runs(ids, reps=3, block=5):
    out = []
    for i in range(0, len(ids), block):
        b = ids[i:i + block]
        out.append("B")
        for p in range(reps):
            out += b if p % 2 == 0 else b[::-1]
            out.append("B")
    return out


def schedule(ids, reps=3, block=5):
    """plan_runs with the block number of every run."""
    out, blk, pos = [], -1, 0
    for i in range(0, len(ids), block):
        blk += 1
        for x in plan_runs(ids[i:i + block], reps, block):
            out.append({"id": x, "block": blk, "pos": pos})
            pos += 1
    return out


def off_props(keys_java=KEYS_JAVA):
    """Every default-on flag false (a stock-on key stays as the game has it), the non-stock NUM defaults at stock,
    plus persistentVbo false."""
    text = open(keys_java).read()
    keys = [m.group(1) for m in re.finditer(r'r\.key\("(\w+)", FLAG, "true", \w+, (true|false)', text) if m.group(2) == "false"]
    keys = [k for k in keys if k != "enabled"]
    return " ".join(k + "=false" for k in keys) + " " + NUM_STOCK + " persistentVbo=false"


def arm_props(row, off):
    """off, then parents, then keys_on (the last key wins)."""
    return " ".join(x for x in (off, row.get("parents", ""), row.get("keys_on", "")) if x)


def mod_run_args(row, arm):
    """A mod row's arms differ in the mod list: the baseline ("B") removes the patch mod, the feature arm keeps it."""
    if row.get("kind") != "mod" or arm != "B":
        return []
    return ["--remove-mod", row["list"].split(",")[-1]]


def reps_needed(sd_pct, effect_pct=2.0):
    return max(3, math.ceil((2 * sd_pct / effect_pct) ** 2))


def _verdict(delta, gain, noise):
    if abs(delta) >= 2.0 and abs(delta) > noise:
        return "win" if gain > 0 else "loss"
    return "neutral"


def score(data, sd_pct, primary="fps"):
    """Per feature: median of its runs per metric, delta % against its block's baseline median, noise, verdict."""
    blocks = {}
    for r in data["runs"]:
        if not r.get("void"):
            blocks.setdefault(r["block"], []).append(r)
    out = []
    for blk, rs in sorted(blocks.items()):
        rs.sort(key=lambda r: r["pos"])
        bases = [r for r in rs if r["id"] == "B"]
        ids = list(dict.fromkeys(r["id"] for r in rs if r["id"] != "B"))
        drift = False
        if len(bases) >= 2:
            a, z = bases[0]["metrics"].get(primary), bases[-1]["metrics"].get(primary)
            if a and z is not None:
                drift = abs((z - a) / a * 100) > 2 * sd_pct.get(primary, 0.0)
        for fid in ids:
            fr = [r for r in rs if r["id"] == fid]
            res = {"id": fid, "block": blk, "runs": len(fr), "drift": drift, "metrics": {}}
            for m in METRICS:
                fv = [r["metrics"][m] for r in fr if r["metrics"].get(m) is not None]
                bv = [r["metrics"][m] for r in bases if r["metrics"].get(m) is not None]
                if not fv or not bv:
                    continue
                f, b = statistics.median(fv), statistics.median(bv)
                if not b:
                    continue
                delta = (f - b) / b * 100
                noise = 2 * sd_pct.get(m, 0.0) / math.sqrt(len(fv))
                gain = delta if m in HIGHER else -delta
                res["metrics"][m] = {"median": f, "base": b, "delta_pct": delta, "noise": noise,
                                     "verdict": _verdict(delta, gain, noise)}
            res["verdict"] = res["metrics"].get(primary, {}).get("verdict", "void")
            out.append(res)
    return out


# ---- running -------------------------------------------------------------------------------------------------

def run_metrics(run_dir):
    """The scene window's metrics plus boot and load seconds; frame metrics are None when the run has no scene window."""
    marks = ab._marks(run_dir)
    m = {"boot_s": ab.boot_seconds(marks), "load_s": ab.load_seconds(marks)}
    try:
        ws, we = frames.window_bounds(marks, "scene")
    except SystemExit:
        return m
    if we is None:
        return m
    iv, step, cpu = [], [], []
    try:
        with open(os.path.join(run_dir, "frames.out")) as f:
            for line in f:
                p = line.split()
                if len(p) < 5:
                    continue
                try:
                    ep, interval, st, c = int(p[0]), float(p[2]), float(p[3]), float(p[4])
                except ValueError:
                    continue
                if ws <= ep <= we and interval > 0:
                    iv.append(interval)
                    step.append(st)
                    cpu.append(c)
    except OSError:
        return m
    if not iv:
        return m
    prof = frames.profile(iv, 60.0)
    m.update(fps=1000.0 / prof["mean"], p99=prof["p99"], p99_9=prof["p99.9"], low1_fps=prof["one_pct_low_fps"],
             cpu_ms=sum(cpu) / len(cpu), step_ms=sum(step) / len(step))
    m.update(present_metrics(run_dir, ws, we))
    return m


def present_metrics(run_dir, ws, we):
    """present_ms / present_fps / present_p99 from present.out (one line per buffer swap), in the scene window; {} without the log.
    In the 3D view the game ticks at 30 Hz and Viewpoint renders several frames per tick, so frames.out (one line per game frame)
    misses the renderer: for Viewpoint rows the swap interval is the frame time (C-198)."""
    iv = []
    try:
        with open(os.path.join(run_dir, "present.out")) as f:
            for line in f:
                p = line.split()
                if len(p) < 6:
                    continue
                try:
                    ep, interval = int(p[0]), float(p[2])
                except ValueError:
                    continue
                if ws <= ep <= we and interval > 0:
                    iv.append(interval)
    except OSError:
        return {}
    if not iv:
        return {}
    prof = frames.profile(iv, 60.0)
    return dict(present_ms=prof["mean"], present_fps=1000.0 / prof["mean"], present_p99=prof["p99"])


PATCH_RE = re.compile(r"patch: (\S+) \| (\S+) \| ([^|]*)\| (on|off|yielded|foreign)")


def scan_console(text, keys, names=()):
    """exceptions: error lines with pzbutter or a tested mod name in the next 12 lines; patch: on / off / n/a for the arm's keys."""
    lines = text.splitlines()
    exc = 0
    needles = ("pzbutter",) + tuple(n.lower() for n in names)
    for i, l in enumerate(lines):
        if "Exception" in l or l.startswith("ERROR"):
            if any(n in "\n".join(lines[i:i + 12]).lower() for n in needles):
                exc += 1
    states = []
    for l in lines:
        m = PATCH_RE.search(l)
        if m and any(k in m.group(3).replace(",", " ").split() for k in keys):
            states.append(m.group(4))
    patch = "n/a" if not states else ("on" if "on" in states else "off")
    return {"exceptions": exc, "patch": patch}


def xid_count(since):
    try:
        out = subprocess.run(["journalctl", "-k", "--since", since, "-g", "NVRM: Xid", "--no-pager"],
                             capture_output=True, text=True).stdout
        return sum(1 for l in out.splitlines() if "NVRM: Xid" in l)
    except OSError:
        return -1


LAUNCHER = os.path.join(os.path.expanduser("~"), ".steam/steam/steamapps/common/ProjectZomboid/ProjectZomboid64.json")


def write_whole(path, text):
    """All or nothing: a kill mid-write must not leave half a copy for the next start to restore."""
    with open(path + ".pzb-tmp", "w") as out:
        out.write(text)
    os.replace(path + ".pzb-tmp", path)


ZB_CFG = os.path.join(os.path.expanduser("~"), ".steam/steam/steamapps/compatdata/108600/pfx/drive_c/users/steamuser/.zombie_buddy/config.json")


class zb_without_pzo:
    """ZombieBuddy preloads every mod its config lists (PZOptPreloader, Lugli_*) whatever its config lists it, whatever the mod list says; a feature run must not
    have it. The config is restored on exit, whatever happens. Task 9's PZO arm does not use featbatch."""

    def __init__(self, path=ZB_CFG, launcher=LAUNCHER):
        self.path, self.saved = path, None
        self.jpath, self.jsaved = launcher, None

    def __enter__(self):
        # A killed earlier run (SIGKILL, power loss) leaves the stripped files behind; the originals sit in <file>.pzb-orig, put them back first.
        for f in (self.jpath, self.path):
            if os.path.exists(f + ".pzb-orig"):
                os.replace(f + ".pzb-orig", f)
                print(f"[featbatch] {os.path.basename(f)} restored from a killed run's copy")
        # SIGTERM/SIGHUP end the process without running __exit__ unless they raise.
        import signal
        for sg in (signal.SIGTERM, signal.SIGHUP):
            signal.signal(sg, lambda n, fr: sys.exit(128 + n))
        # PZOptPreloader leaves AOT record/cache args in the launcher json; without it they turn the run into a cache dump that quits at ~45 s.
        try:
            self.jsaved = open(self.jpath).read()
            write_whole(self.jpath + ".pzb-orig", self.jsaved)
            j = json.loads(self.jsaved)
            keep = [a for a in j.get("vmArgs", []) if "AOT" not in a and not a.startswith("-Dpzoptpreloader.")]
            if len(keep) != len(j.get("vmArgs", [])):
                j["vmArgs"] = keep
                open(self.jpath, "w").write(json.dumps(j, indent=2))
                print("[featbatch] AOT/pzoptpreloader args taken out of the launcher json (restored at exit)")
        except (OSError, ValueError):
            self.jsaved = None
        try:
            self.saved = open(self.path).read()
            write_whole(self.path + ".pzb-orig", self.saved)
        except OSError:
            return self
        cfg = json.loads(self.saved)
        pre = cfg.get("preload_mods", {})
        drop = [k for k in pre if not k.startswith("PZButter")]
        for k in drop:
            del pre[k]
        # PZButter's preload must run before PZButter_ExpandedStorage's, or IsoGameCharacter loads first and the worker keys stay off.
        if "PZButter" in pre:
            cfg["preload_mods"] = {"PZButter": pre["PZButter"], **{k: v for k, v in pre.items() if k != "PZButter"}}
            drop = drop or ["(reordered: PZButter first)"]
        if drop:
            json.dump(cfg, open(self.path, "w"), indent=2)
            print(f"[featbatch] {drop} taken out of the ZombieBuddy preload list (restored at exit)")
        return self

    def __exit__(self, *exc):
        if self.jsaved is not None:
            open(self.jpath, "w").write(self.jsaved)
            os.path.exists(self.jpath + ".pzb-orig") and os.remove(self.jpath + ".pzb-orig")
        if self.saved is not None:
            open(self.path, "w").write(self.saved)
            os.path.exists(self.path + ".pzb-orig") and os.remove(self.path + ".pzb-orig")
            print("[featbatch] ZombieBuddy config restored")
        return False


def row_by_id(rows, rid):
    for r in rows:
        if r["id"] == rid:
            return r
    raise SystemExit("unknown feature id: " + rid)


def run_args_for(row, arm, scene, list_name, fps):
    """The run.sh argument list (after the program name) for one run: props, mod args and the frame cap."""
    off = off_props()
    base_row = {"parents": "", "keys_on": ""}
    if arm == "B" or row is None:
        r = base_row
    elif row.get("kind") == "mod":
        r = base_row
    else:
        r = row
    props = arm_props(r, off) + " " + COMMON + " " + SCENE_OVERRIDES.get(scene, "")
    if row is not None and row.get("kind") == "mod":
        props += " handlerCensus=true"   # the KI5/Tsar modules refuse to start without it
    args = ["--fps", fps] + (mod_run_args(row, arm) if row is not None else [])
    return props.strip(), args


def execute(a, rows, sched, meta):
    if not a.dry_run:
        with zb_without_pzo():
            return _execute(a, rows, sched, meta)
    return _execute(a, rows, sched, meta)


def _execute(a, rows, sched, meta):
    data = {"meta": meta, "runs": []}
    if os.path.exists(a.json):
        try:
            old = json.load(open(a.json))
        except ValueError:
            old = None
        if old and old.get("meta") == meta:
            data = old
            print("resuming %s: %d run(s) done" % (a.json, len(data["runs"])))
    for item in sched[len(data["runs"]):]:
        row = None if item["id"] == "B" else row_by_id(rows, item["id"])
        save = a.save or (row or {}).get("save", "")
        list_name = a.list
        # a mod row's save carries its own mod list; the baseline of a core row uses the arm of the first mod row's... none
        if row is not None and row.get("kind") == "mod":
            list_name = "save"
            save = a.save or row["save"]
        arm_row = row
        if item["id"] == "B" and a.ids_rows and a.ids_rows[0].get("kind") == "mod":
            arm_row = a.ids_rows[0]
            list_name, save = "save", a.save or arm_row["save"]
        props, extra = run_args_for(arm_row, "B" if item["id"] == "B" else "F", a.scene, list_name, a.fps)
        argv = [RUN_SH, "--scene", a.scene, "--list", list_name, "--save", save, "--props", props, "--out", a.out] + extra
        if a.dry_run:
            print(" ".join(shlex.quote(x) for x in argv))
            continue
        since = time.strftime("%Y-%m-%d %H:%M:%S")
        for attempt in range(3):   # steam -applaunch sometimes starts no game (seen twice in 95 runs): wait and retry
            try:
                run_dir = ab.run_once(RUN_SH, a.scene, list_name, save, props, a.out, " ".join(shlex.quote(x) for x in extra))
                break
            except SystemExit as e:
                print("run failed (%s), attempt %d/3" % (e, attempt + 1))
                if attempt == 2:
                    raise
                time.sleep(90)
        try:
            console = open(os.path.join(run_dir, "console.txt"), errors="replace").read()
        except OSError:
            console = ""
        keys = [t.split("=")[0] for t in ((row or {}).get("keys_on") or "").split()]
        scan = scan_console(console, keys, [(row or {}).get("id", "").split(":")[-1]] if row else [])
        xid = xid_count(since)
        void = None
        if xid != 0:
            void = "xid" if xid > 0 else "xid journal unreadable"
        elif row is not None and row.get("kind") in ("perf", "fix") and keys and scan["patch"] == "off":
            void = "patch not applied"
        rec = dict(item, dir=os.path.basename(run_dir), metrics=run_metrics(run_dir), xid=xid, **scan)
        if void:
            rec["void"] = void
            print("VOID %s: %s" % (run_dir, void))
        data["runs"].append(rec)
        tmp = a.json + ".tmp"
        json.dump(data, open(tmp, "w"), indent=1, sort_keys=True)
        os.replace(tmp, a.json)
        print("run %d/%d %s: %s" % (len(data["runs"]), len(sched), item["id"], run_dir))
    return data


def calibrate(a):
    out = {"scene": a.scene, "runs": a.runs, "metrics": {}}
    sched = [{"id": "B", "block": 0, "pos": i} for i in range(a.runs)]
    meta = {"calibrate": a.scene, "runs": a.runs, "save": a.save, "fps": a.fps}
    a.ids_rows = []
    data = execute(a, [], sched, meta)
    if a.dry_run:
        return
    for m in METRICS:
        v = [r["metrics"][m] for r in data["runs"] if not r.get("void") and r["metrics"].get(m) is not None]
        if len(v) >= 2 and statistics.mean(v):
            sd = statistics.stdev(v) / statistics.mean(v) * 100
            out["metrics"][m] = {"mean": statistics.mean(v), "sd_pct": sd, "reps_needed": reps_needed(sd)}
    path = "calib-%s.json" % a.scene
    json.dump(out, open(path, "w"), indent=1)
    print(json.dumps(out, indent=1))


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--scene", required=True)
    ap.add_argument("--list", default="bare")
    ap.add_argument("--save", default="")
    ap.add_argument("--ids", default="")
    ap.add_argument("--fps", default="uncapped")
    ap.add_argument("--reps", type=int, default=3)
    ap.add_argument("--json", default="featbatch.json")
    ap.add_argument("--out", default=os.path.join(os.path.expanduser("~"), "Zomboid/pzbutter-runs"))
    ap.add_argument("--matrix", default=os.path.join(HERE, "featmatrix.tsv"))
    ap.add_argument("--calibrate", action="store_true")
    ap.add_argument("--runs", type=int, default=6)
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args(argv)
    if a.calibrate:
        if not a.save:
            raise SystemExit("--calibrate needs --save")
        return calibrate(a)
    rows = featmatrix.load(a.matrix)
    ids = [i for i in a.ids.split(",") if i]
    if not ids:
        raise SystemExit("--ids is empty")
    a.ids_rows = [row_by_id(rows, i) for i in ids]
    if len({r.get("save") for r in a.ids_rows if r.get("kind") == "mod"}) > 1:
        raise SystemExit("mod rows of different targets do not share a block: each target has its own baseline")
    sched = schedule(ids, a.reps)
    meta = {"scene": a.scene, "list": a.list, "save": a.save, "ids": ids, "reps": a.reps, "fps": a.fps}
    data = execute(a, rows, sched, meta)
    if not a.dry_run:
        sd = {}
        cal = "calib-%s.json" % a.scene
        if os.path.exists(cal):
            sd = {m: v["sd_pct"] for m, v in json.load(open(cal))["metrics"].items()}
        print(json.dumps(score(data, sd), indent=1))
    return data


if __name__ == "__main__":
    main()
