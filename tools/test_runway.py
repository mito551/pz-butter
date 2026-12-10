#!/usr/bin/env python3
"""C-010: runway.py on a fixture census.out and three tiny compiled classes (testdata/runway): W writes A.f, R reads A.f and A.g;
only A.f is written in the pre-work, so exactly one conflict. Run: python3 -m unittest tools/test_runway.py"""
import io
import os
import sys
import tempfile
import unittest

here = os.path.dirname(os.path.abspath(__file__))
if here not in sys.path:
    sys.path.insert(0, here)
import runway


class RunwayTest(unittest.TestCase):
    def test_conflict_and_clear(self):
        d = os.path.join(here, "testdata", "runway")
        buf = io.StringIO()
        conflicts, unknown = runway.run(os.path.join(d, "census.out"), os.path.join(d, "classes"), buf)
        out = buf.getvalue().strip().split("\n")
        self.assertEqual((conflicts, unknown), (1, 0), out)
        self.assertEqual(out[0], "zombie/A.f | Top.pre@5 | Top.calm@9", out)
        self.assertEqual(out[-1], "RUNWAY: 1 conflicts", out)

        with tempfile.TemporaryDirectory() as tmp:
            clear = os.path.join(tmp, "clear.out")
            with open(os.path.join(d, "census.out")) as fh:
                t = fh.read().replace(" 1\n0 SHARED", " 0\n0 SHARED").replace("invokestatic:zombie/W.write:()V 1", "invokestatic:zombie/W.write:()V 0")
            with open(clear, "w") as fh:
                fh.write(t)
            buf = io.StringIO()
            self.assertEqual(runway.run(clear, os.path.join(d, "classes"), buf), (0, 0))
            self.assertEqual(buf.getvalue().strip(), "RUNWAY: clear")


if __name__ == "__main__":
    unittest.main()
