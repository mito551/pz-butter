"""swap.py in a temp profile: whatever kills a script, the user's files come back."""
import contextlib
import io
import json
import os
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import swap

SWAP = os.path.join(HERE, "swap.py")


class Swap(unittest.TestCase):
    def setUp(self):
        t = tempfile.TemporaryDirectory()
        self.addCleanup(t.cleanup)
        self.t = os.path.realpath(t.name)
        self.z = os.path.join(self.t, "Zomboid")
        for d in ("mods", "Lua"):
            os.makedirs(os.path.join(self.z, d))
        for p in (mock.patch.dict(os.environ, {"Z": self.z}), mock.patch.object(swap, "game_running", lambda: False),
                  mock.patch.object(swap, "RETRY_S", 0)):
            p.start()
            self.addCleanup(p.stop)
        self.out = io.StringIO()
        redirect = contextlib.redirect_stdout(self.out)
        redirect.__enter__()
        self.addCleanup(redirect.__exit__, None, None, None)
        self.list = self.write("mods/default.txt", "user")

    def write(self, name, text):
        p = os.path.join(self.z, name)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w") as f:
            f.write(text)
        return p

    def read(self, name):
        with open(os.path.join(self.z, name)) as f:
            return f.read()

    def script(self, body):
        """A bash script that swaps files the way run.sh does; it prints `ready` and is killed or left to end by the test."""
        p = subprocess.Popen(["bash", "-c", 'swap() { python3 "%s" "$@"; }\n%s' % (SWAP, body)], stdout=subprocess.PIPE, text=True,
                             start_new_session=True)
        self.addCleanup(p.stdout.close)
        self.addCleanup(p.wait)
        self.addCleanup(lambda: p.poll() is None and os.killpg(p.pid, signal.SIGKILL))
        for line in p.stdout:
            if line.strip() == "ready":
                return p
        self.fail("the script ended before it was ready")

    def kill(self, p):
        os.killpg(p.pid, signal.SIGKILL)
        p.wait()

    def swaps(self):
        return sorted(n for n in os.listdir(swap.root()) if n != "lock")

    # --- killed scripts

    def test_a_killed_script_is_recovered(self):
        self.write("options.ini", "user")
        p = self.script('swap begin --by run --owner $$ "$Z/mods/default.txt" "$Z/PZButter.properties"\n'
                        'echo test > "$Z/mods/default.txt"; echo test > "$Z/PZButter.properties"; echo ready; sleep 60')
        self.assertEqual(swap.recover(), 0, "its script still runs")
        self.assertEqual(self.read("mods/default.txt"), "test\n")
        self.kill(p)
        self.assertEqual(swap.recover(), 1)
        self.assertEqual(self.read("mods/default.txt"), "user")
        self.assertFalse(os.path.exists(os.path.join(self.z, "PZButter.properties")), "it did not exist before the run")
        self.assertEqual(swap.recover(), 0)

    def test_a_killed_queue_with_a_run_inside_ends_at_the_users_files(self):
        p = self.script('swap begin --by queue --owner $$ "$Z/mods/default.txt"; echo queue > "$Z/mods/default.txt"\n'
                        'bash -c \'python3 "%s" begin --by run --owner $$ "$Z/mods/default.txt"; echo run > "$Z/mods/default.txt"; echo ready; sleep 60\''
                        % SWAP)
        self.kill(p)
        swap.begin("next", [self.list])
        self.assertEqual(self.read("mods/default.txt"), "user", "begin recovers first: a test list is never saved as the user's")
        swap.end(os.getpid())
        self.assertEqual(self.read("mods/default.txt"), "user")

    def test_only_the_killed_run_is_undone_while_its_queue_runs(self):
        swap.begin("queue", [self.list])
        self.write("mods/default.txt", "queue")
        self.kill(self.script('swap begin --by run --owner $$ "$Z/mods/default.txt"; echo run > "$Z/mods/default.txt"; echo ready; sleep 60'))
        self.assertEqual(swap.recover(), 1)
        self.assertEqual(self.read("mods/default.txt"), "queue")
        swap.end(os.getpid())
        self.assertEqual(self.read("mods/default.txt"), "user")

    def test_the_queue_waits_for_a_run_that_is_still_restoring(self):
        swap.begin("queue", [self.list])
        self.write("mods/default.txt", "queue")
        self.script('swap begin --by run --owner $$ "$Z/mods/default.txt"; echo run > "$Z/mods/default.txt"; echo ready\n'
                    'sleep 1; swap end --owner $$')
        swap.end(os.getpid())
        self.assertEqual(self.read("mods/default.txt"), "user", "the run's late restore must not put the queue's list back")
        time.sleep(1)
        self.assertEqual(self.read("mods/default.txt"), "user")

    def test_a_dead_process_whose_number_is_in_use_again(self):
        folder = swap.begin("run", [self.list])
        self.write("mods/default.txt", "test")
        rec = json.loads(self.read(os.path.join(folder, "record.json")))
        rec["owner"] = rec["owner"] + "9"   # same number, other start time
        self.write(os.path.join(folder, "record.json"), json.dumps(rec))
        self.assertEqual(swap.recover(), 1)

    def test_what_the_user_changed_after_the_kill_is_kept_aside(self):
        self.kill(self.script('swap begin --by run --owner $$ "$Z/mods/default.txt"; echo ready; sleep 60'))
        self.write("mods/default.txt", "changed by hand")
        swap.recover()
        self.assertEqual(self.read("mods/default.txt"), "user")
        kept = os.path.join(swap.root(), self.swaps()[0], "replaced/default.txt")
        self.assertEqual(self.read(kept), "changed by hand")
        self.assertIn(kept, self.out.getvalue(), "the log names it")
        for _ in range(3):
            swap.begin("later", [self.list])
            swap.end(os.getpid())
        self.assertTrue(os.path.exists(kept), "never deleted")

    def test_nothing_is_touched_while_the_game_runs(self):
        self.kill(self.script('swap begin --by run --owner $$ "$Z/mods/default.txt"; echo test > "$Z/mods/default.txt"; echo ready; sleep 60'))
        with mock.patch.object(swap, "game_running", lambda: True), self.assertRaisesRegex(swap.SwapError, "close the game"):
            swap.recover()
        self.assertEqual(self.read("mods/default.txt"), "test\n")

    # --- what comes back

    def test_a_pattern_comes_back_exactly(self):
        jar = self.write("mods/PZButter/42/x.jar", "installed")
        os.utime(jar, (1000, 1000))
        self.write("mods/Other/x", "other")
        swap.begin("queue", [os.path.join(self.z, "mods/PZButter*")])
        self.write("mods/PZButter/42/x.jar", "test build")
        self.write("mods/PZButter/42/new.jar", "test build")
        self.write("mods/PZButter_New/x.jar", "test build")
        self.write("mods/Other/x", "not swapped")
        self.assertTrue(swap.reset([os.path.join(self.z, "mods/PZButter*")]), "between two rows")
        self.assertEqual(sorted(os.listdir(os.path.join(self.z, "mods"))), ["Other", "PZButter", "default.txt"])
        self.write("mods/PZButter_New/x.jar", "second row")
        swap.end(os.getpid())
        self.assertEqual(sorted(os.listdir(os.path.join(self.z, "mods"))), ["Other", "PZButter", "default.txt"])
        self.assertEqual((os.listdir(os.path.dirname(jar)), self.read(jar), os.stat(jar).st_mtime), (["x.jar"], "installed", 1000))
        self.assertEqual(self.read("mods/Other/x"), "not swapped")

    def test_merge_leaves_new_files(self):
        self.write("Lua/ModOptions.ini", "user")
        self.write("Lua/modprofile.json", "old")
        swap.begin("run", [], merge=[os.path.join(self.z, "Lua")])
        for f in ("ModOptions.ini", "modprofile.json", "sub/new.ini"):
            self.write("Lua/" + f, "run")
        swap.end(os.getpid())
        self.assertEqual([self.read("Lua/" + f) for f in ("ModOptions.ini", "modprofile.json", "sub/new.ini")], ["user", "run", "run"])

    def test_a_link_in_the_path_stays_a_link(self):
        real = self.write(os.path.join(self.t, "real.ini"), "user")
        os.symlink(real, os.path.join(self.z, "options.ini"))
        swap.begin("run", [os.path.join(self.z, "options.ini")])
        self.write("options.ini", "test")
        swap.end(os.getpid())
        self.assertTrue(os.path.islink(os.path.join(self.z, "options.ini")))
        self.assertEqual(self.read(real), "user")

    # --- failures and leftovers

    def test_a_failed_restore_says_so_and_can_be_repaired(self):
        swap.begin("run", [self.list])
        self.write("mods/default.txt", "test")
        with mock.patch.object(swap, "copy", side_effect=OSError("disk full")) as c, self.assertRaises(swap.SwapError) as e:
            swap.end(os.getpid())
        self.assertEqual(c.call_count, 2, "tried twice")
        for part in ("RESTORE FAILED", self.list, "disk full", "swap.py recover"):
            self.assertIn(part, str(e.exception))
        swap.end(os.getpid())
        self.assertEqual(self.read("mods/default.txt"), "user")

    def test_the_command_exits_1_on_failure(self):
        os.makedirs(swap.root())
        self.write(swap.OLD_POINTER, os.path.join(self.t, "gone"))
        r = subprocess.run([sys.executable, SWAP, "recover"], capture_output=True, text=True)
        self.assertEqual((r.returncode, "RESTORE FAILED" in r.stderr), (1, True))
        self.assertTrue(os.path.exists(os.path.join(self.z, swap.OLD_POINTER)), "the pointer stays")

    def test_two_outer_backups_are_kept_and_no_inner_one(self):
        for _ in range(4):
            swap.begin("queue", [self.list])
            p = self.script('swap begin --by run --owner $$ "$Z/mods/default.txt"; swap end --owner $$; echo ready')
            p.wait()
            swap.end(os.getpid())
        self.assertEqual(self.swaps(), ["000003-queue", "000004-queue"])

    def test_install_is_refused_while_the_mods_are_swapped(self):
        mod = os.path.join(self.z, "mods/PZButter")
        swap.recover([mod])
        swap.begin("queue", [os.path.join(self.z, "mods/PZButter*")])
        with self.assertRaisesRegex(swap.SwapError, "queue .* has .* swapped"):
            swap.recover([mod])
        swap.end(os.getpid())
        swap.recover([mod])

    def test_a_run_of_an_older_checkout_is_recovered(self):
        bak = os.path.join(self.t, "run/.backup")
        json64 = os.path.join(self.t, "game/ProjectZomboid64.json")
        for f in ("default.txt", "options.ini", "Lua/ModOptions.ini", "Lua/modprofile.json", "ProjectZomboid64.json"):
            self.write(os.path.join(bak, f), "user")
        for f in ("done", ".absent.PZButter.properties"):
            self.write(os.path.join(bak, f), "")
        for f in ("mods/default.txt", "options.ini", "PZButter.properties", "Lua/ModOptions.ini", "Lua/modprofile.json"):
            self.write(f, "run")
        self.write(json64, "run")
        self.write(swap.OLD_POINTER, bak + "\n")
        with mock.patch.dict(os.environ, {"PZ_DIR": os.path.dirname(json64)}):
            self.assertEqual(swap.recover(), 1)
        self.assertEqual([self.read(f) for f in ("mods/default.txt", "options.ini", "Lua/ModOptions.ini", "Lua/modprofile.json")],
                         ["user", "user", "user", "run"])
        self.assertEqual(self.read(json64), "user")
        self.assertEqual([os.path.exists(os.path.join(self.z, f)) for f in ("PZButter.properties", swap.OLD_POINTER)], [False, False])


if __name__ == "__main__":
    unittest.main()
