"""queue.sh with a stub run.sh in a temp home: rows, the pause after a failed restore, and the user's files at the end."""
import json
import os
import signal
import subprocess
import sys
import tempfile
import time
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))

# What run.sh does to the files; the row's scene says how it ends.
RUN = '''#!/usr/bin/env bash
while [[ $# -gt 0 ]]; do case "$1" in --scene) scene=$2; shift ;; --timeout) echo "$scene $2" >> "$HOME/limits.txt"; shift ;; esac; shift; done
echo "$scene $(cat "$HOME/Zomboid/mods/PZButter/42/media/java/common/PZButter.jar") $(cat "$PZ_DIR/projectzomboid/ProjectZomboid64.json")" >> "$HOME/runs.txt"
rm -f "$HOME/Zomboid/pzbutter/woven/"*   # the mod does this without the user's settings
python3 "%s/swap.py" begin --by run.sh --owner $$ "$HOME/Zomboid/mods/default.txt"
echo run > "$HOME/Zomboid/mods/default.txt"
echo '{"vmArgs": ["left by a run"]}' > "$PZ_DIR/projectzomboid/ProjectZomboid64.json"
case $scene in
    killed) kill -9 $$ ;;
    broken) echo "$HOME/no-such-backup" > "$HOME/Zomboid/pzbutter-pending-restore" ;;   # nothing can repair this but a person or an agent
    sleep) echo ready > "$HOME/ready"; sleep 60 ;;
esac
[[ $scene == broken ]] || python3 "%s/swap.py" end --owner $$
''' % (HERE, HERE)


class Queue(unittest.TestCase):
    def setUp(self):
        t = tempfile.TemporaryDirectory()
        self.addCleanup(t.cleanup)
        self.home = os.path.realpath(t.name)
        jar = "mods/PZButter/42/media/java/common/PZButter.jar"
        self.user = {"Zomboid/" + jar: "installed", "Zomboid/mods/default.txt": "user", "Zomboid/pz-luajit.properties": "enabled=true\n",
                     "Zomboid/LuaBudget.properties": "user", ".zombie_buddy/config.json": json.dumps({"preload_mods": {"Lugli_FastLoading": {}}}),
                     ".zombie_buddy/mod_approvals.json": json.dumps({"mods": []}),
                     "game/projectzomboid/ProjectZomboid64.json": '{"vmArgs": []}', "game/projectzomboid/pz-luajit.jar": "user",
                     "Zomboid/pzbutter/woven/woven.jar": "user", "Zomboid/pzbutter/woven/woven.txt": "user"}
        for name, text in self.user.items():
            self.write(name, text)
        self.write("game/projectzomboid/projectzomboid.jar", "")
        self.write("wt/build/" + jar.replace("mods/", "mod/", 1), "build")
        self.write("wt/build/mod/PZButter_Extra/mod.info", "build")
        self.write("wt/tools/run.sh", RUN, 0o755)
        self.write("bin/pgrep", "#!/bin/sh\nexit 1\n", 0o755)   # no game, build or other queue, whatever runs on this machine
        self.env = dict(os.environ, HOME=self.home, PZ_DIR=self.home + "/game", SAVE="Sandbox/x", GAP="0", MIN_MB="0",
                        PATH=self.home + "/bin:" + os.environ["PATH"])
        for k in ("Z", "DRY", "END"):
            self.env.pop(k, None)

    def write(self, name, text, mode=0o644):
        p = os.path.join(self.home, name)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w") as f:
            f.write(text)
        os.chmod(p, mode)

    def read(self, name):
        with open(os.path.join(self.home, name)) as f:
            return f.read()

    def start(self, *scenes):
        self.write("q/rows.txt", "# a comment\n" + "".join("%s|%s|wt=%s/wt nolugli%s|a=1|\n" % (s, s, self.home, " play" if s == "S7" else "") for s in scenes))
        p = subprocess.Popen(["bash", os.path.join(HERE, "queue.sh"), self.home + "/q"], env=self.env, text=True, start_new_session=True,
                             stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        self.addCleanup(p.stdout.close)
        self.addCleanup(lambda: p.poll() is None and (os.killpg(p.pid, signal.SIGKILL), p.wait()))
        return p

    def wait_for(self, name):
        for _ in range(1200):   # up to a minute: a full build beside it makes the script slow
            if os.path.exists(os.path.join(self.home, name)):
                return
            time.sleep(0.05)
        self.fail("no " + name)

    def check_users_files(self):
        self.assertEqual({n: self.read(n) for n in self.user}, self.user)
        self.assertEqual(sorted(os.listdir(self.home + "/Zomboid/mods")), ["PZButter", "default.txt"])

    def test_rows_run_on_the_build_and_the_users_files_come_back(self):
        p = self.start("one", "killed", "two", "S7")
        out = p.communicate(timeout=120)[0]
        self.assertEqual(p.returncode, 0, out)
        self.assertEqual(self.read("runs.txt").splitlines(), [s + ' build {"vmArgs": []}' for s in ("one", "killed", "two", "S7")],
                         "every row starts on its checkout's build and the user's launcher json")
        self.assertEqual(sorted(f for f in os.listdir(self.home + "/q/out") if f.endswith(".done")), ["S7.done", "one.done", "two.done"])
        self.assertEqual(self.read("limits.txt").splitlines(), ["one 900", "killed 900", "two 900", "S7 10800"], "only a row someone plays gets 3 hours")
        self.check_users_files()

    def test_a_failed_restore_pauses_the_queue_until_it_is_repaired(self):
        p = self.start("broken", "two")
        self.wait_for("q/hold")
        time.sleep(0.5)
        self.assertNotIn("two", self.read("runs.txt"), "no launch on files that are not back")
        os.remove(self.home + "/Zomboid/pzbutter-pending-restore")
        os.remove(self.home + "/q/hold")
        out = p.communicate(timeout=40)[0]
        self.assertIn("RESTORE FAILED at broken", out)
        self.assertIn("Check the files by hand", out)
        self.assertIn("two build", self.read("runs.txt"))
        self.check_users_files()

    def test_a_killed_queue_is_recovered_by_the_next_script(self):
        p = self.start("sleep")
        self.wait_for("ready")
        os.killpg(p.pid, signal.SIGKILL)
        p.wait()
        subprocess.run(["pkill", "-KILL", "-s", str(p.pid)], check=False)   # timeout puts run.sh in a process group of its own
        self.assertEqual(self.read("Zomboid/mods/default.txt"), "run\n")
        r = subprocess.run([sys.executable, HERE + "/swap.py", "recover"], env=self.env, capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stderr)
        self.check_users_files()


if __name__ == "__main__":
    unittest.main()
