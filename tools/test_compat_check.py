import subprocess, sys, unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


class CompatCheck(unittest.TestCase):
    """C-241 layer 1: the coordination tables (ChadCoord, LugliCoord) agree with Keys.java; wired into build.sh through unittest discover."""

    def test_tables_have_no_errors(self):
        r = subprocess.run([sys.executable, str(ROOT / "tools" / "compat_check.py"), str(ROOT / "src" / "pzbutter")], capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stdout)


if __name__ == "__main__":
    unittest.main()
