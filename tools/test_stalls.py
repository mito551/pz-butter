#!/usr/bin/env python3
"""Fixture test for stalls.py: python3 -m unittest tools/test_stalls.py"""
import io
import os
import sys
import unittest
from contextlib import redirect_stdout

here = os.path.dirname(os.path.abspath(__file__))
if here not in sys.path:
    sys.path.insert(0, here)
import stalls


class StallsTest(unittest.TestCase):
    def test_fixture_stalls(self):
        d = os.path.join(here, "testdata", "stalls")
        frames = stalls.read(f"{d}/frames.out", 5)
        host = stalls.read(f"{d}/host.log", 7)
        rows, sm = stalls.analyse(frames, host)
        self.assertEqual(sm["stalls"], 2, sm)
        self.assertEqual(sm["worst"], 900.0, sm)
        calm, pressed = rows
        self.assertFalse(calm[6], "the 400 ms stall has a calm host")
        self.assertLess(calm[4], 1, "the 400 ms stall has a calm host")
        self.assertTrue(pressed[6], "the 900 ms stall follows pressure and a swap fall")
        self.assertGreater(pressed[4], 5)
        self.assertGreaterEqual(pressed[5], 800)
        self.assertEqual(sm["withHostPressure"], 1)
        self.assertEqual(sm["withoutHost"], 1)
        self.assertEqual(stalls.analyse(frames, [])[1]["stalls"], 2)
        self.assertEqual(stalls.analyse([], host)[1]["stalls"], 0)
        self.assertEqual(stalls.analyse(frames, host, over=500)[1]["stalls"], 1)
        with redirect_stdout(io.StringIO()):
            self.assertEqual(stalls.main([d]), 0)


if __name__ == "__main__":
    unittest.main()
