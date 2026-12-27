"""run.sh from start to end with a stub game in a temp home: the user's files come back after a normal run and after a kill."""
import os
import signal
import subprocess
import sys
import tempfile
import time
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
JAR = "42/media/java/common/PZButter.jar"
LIST = "mods\n{\n    mod = ZombieBuddy,\n    mod = PZButter,\n}\n"

# The game: writes what the real one writes during a run, then quits (or stays, for the kill).
GAME = '''#!/usr/bin/env bash
cp "$HOME/Zomboid/PZButter.properties" "$HOME/seen.properties"
(
    rm -f "$HOME/Zomboid/pzbutter/woven/"*; echo test > "$PZ_DIR/projectzomboid/ProjectZomboid64.json"   # as the mod does without the user's settings
    mkdir -p "$HOME/Zomboid/pzbutter"; echo "mark scene.start 1" > "$HOME/Zomboid/pzbutter/marks.out"
    echo game > "$HOME/Zomboid/Lua/ModOptions.ini"; echo volume=1 >> "$HOME/Zomboid/options.ini"
    if [[ -e $HOME/stay ]]; then exec sleep 60; fi
    until [[ -e $HOME/found ]]; do sleep 0.1; done   # run.sh looks once a second: a game that quit before the first look is waited for 3 minutes
    exec sleep 1
) > /dev/null 2>&1 &
echo $! > "$HOME/game.pid"
'''
PGREP = '''#!/usr/bin/env bash
case "$*" in
    "-x steam") exit 0 ;;
    "-x ProjectZomboid6") p=$(cat "$HOME/game.pid" 2>/dev/null) && kill -0 "$p" 2>/dev/null && touch "$HOME/found" && echo "$p" ;;
    *) exit 1 ;;
esac
'''


class Run(unittest.TestCase):
    def setUp(self):
        t = tempfile.TemporaryDirectory(ignore_cleanup_errors=True)
        self.addCleanup(t.cleanup)
        self.home = os.path.realpath(t.name)
        self.user = {"Zomboid/mods/default.txt": "the user's list", "Zomboid/options.ini": "uncappedFPS=false\nvolume=9\n",
                     "Zomboid/latestSave.ini": "mine\nSandbox\n", "Zomboid/Lua/ModOptions.ini": "user",
                     "Zomboid/pzbutter/woven/woven.jar": "user", "Zomboid/pzbutter/woven/woven.txt": "user", "game/projectzomboid/ProjectZomboid64.json": "names woven.jar"}
        for name, text in self.user.items():
            self.write(name, text)
        for name, text in {"repo/src/x": "", "repo/mod/PZButter/x": "", "Zomboid/Saves/Sandbox/s/mods.txt": LIST, "game/projectzomboid/ZombieBuddy.jar": "",
                           "game/projectzomboid/profile.jfc": '<configuration><event name="jdk.ExecutionSample"><setting name="period">20 ms</setting></event></configuration>',
                           "repo/build/mod/PZButter/" + JAR: "jar", "repo/build/mod/PZButter/" + JAR + ".zbs": "", "Zomboid/mods/PZButter/" + JAR: "jar"}.items():
            self.write(name, text)
        os.symlink(HERE, self.home + "/repo/tools")   # run.sh checks the build next to its own tools folder
        self.write("game/projectzomboid.sh", GAME, 0o755)
        self.write("bin/pgrep", PGREP, 0o755)
        self.env = dict(os.environ, HOME=self.home, PZ_DIR=self.home + "/game", MEMGATE="0", PZB_HEADLESS="1", DISPLAY=":none",
                        PATH=self.home + "/bin:" + os.environ["PATH"])
        self.env.pop("Z", None)

    def write(self, name, text, mode=0o644):
        p = os.path.join(self.home, name)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w") as f:
            f.write(text)
        os.chmod(p, mode)

    def read(self, name):
        with open(os.path.join(self.home, name)) as f:
            return f.read()

    def run_sh(self, *more):
        p = subprocess.Popen(["bash", self.home + "/repo/tools/run.sh", "--scene", "S3", "--list", "bare", "--save", "Sandbox/s", "--props", "aKey=true",
                              "--out", self.home + "/out", *more], env=self.env, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, start_new_session=True)
        self.addCleanup(p.stdout.close)
        self.addCleanup(lambda: p.poll() is None and (os.killpg(p.pid, signal.SIGKILL), p.wait()))
        return p

    def check_users_files(self):
        self.assertEqual({n: self.read(n) for n in self.user}, self.user)
        self.assertFalse(os.path.exists(self.home + "/Zomboid/PZButter.properties"), "it did not exist before the run")

    def test_a_run_gives_everything_back(self):
        p = self.run_sh()
        out = p.communicate(timeout=50)[0]
        self.assertEqual(p.returncode, 0, out)
        self.assertIn("aKey=true", self.read("seen.properties"), "the game ran with the test's settings")
        self.check_users_files()

    def test_a_killed_run_is_recovered(self):
        self.write("stay", "")
        p = self.run_sh()
        for _ in range(400):
            if os.path.exists(self.home + "/game.pid") or p.poll() is not None:
                break
            time.sleep(0.05)
        time.sleep(0.3)
        os.killpg(p.pid, signal.SIGKILL)   # run.sh and the game
        p.wait()
        self.assertNotEqual(self.read("Zomboid/mods/default.txt"), self.user["Zomboid/mods/default.txt"])
        r = subprocess.run([sys.executable, HERE + "/swap.py", "recover"], env=self.env, capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stderr)
        self.check_users_files()

    def test_a_dry_run_changes_nothing(self):
        out = self.run_sh("--dry-run").communicate(timeout=30)[0]
        self.assertIn("dry run done", out)
        self.assertNotIn("your files are saved", out)
        self.check_users_files()


if __name__ == "__main__":
    unittest.main()
