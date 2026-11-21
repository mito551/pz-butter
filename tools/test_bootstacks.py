import contextlib
import io
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bootstacks

FIXTURE = """\
m 0 premain
s 50 A.run;Main.main
s 100 B.wait;A.run;Main.main
s 150 B.wait;A.run;Main.main
m 200 zb.loadMods
s 250 C.scan;Z.load;Main.main
m 300 game.loadMods
s 350 D.list;Main.main
s 400 D.list;Main.main
s 450 B.wait;Main.main
s 480 E.x;Main.main
m 500 world.enter
"""


class Windows(unittest.TestCase):
    def test_three_windows(self):
        w = bootstacks.analyze(FIXTURE.splitlines(), 2)
        self.assertEqual([x["name"] for x in w], ["premain>zb.loadMods", "zb.loadMods>game.loadMods", "game.loadMods>world.enter"])
        self.assertEqual([x["seconds"] for x in w], [0.2, 0.1, 0.2])
        self.assertEqual([x["samples"] for x in w], [3, 1, 4])
        self.assertEqual(w[0]["leaves"], [("B.wait", 2), ("A.run", 1)])
        self.assertEqual(w[2]["leaves"], [("D.list", 2), ("B.wait", 1)])
        self.assertEqual(w[0]["anywhere"], [("A.run", 3), ("Main.main", 3)])

    def test_cli_prints_seconds_and_share(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            bootstacks.report(FIXTURE.splitlines(), 1)
        text = out.getvalue()
        self.assertIn("premain>zb.loadMods 0.2 s", text)
        self.assertIn("B.wait 67%", text)


if __name__ == "__main__":
    unittest.main()
