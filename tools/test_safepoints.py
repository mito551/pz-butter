#!/usr/bin/env python3
"""Fixture test for safepoints.py: python3 -m unittest tools/test_safepoints.py"""
import os
import sys
import tempfile
import unittest

here = os.path.dirname(os.path.abspath(__file__))
if here not in sys.path:
    sys.path.insert(0, here)
import safepoints

LOG = """\
[2026-12-12T13:42:40.625+0100][10.000s][safepoint   ] Safepoint "RedefineClasses", Time since last: 1518330800 ns, Reaching safepoint: 46900 ns, At safepoint: 292229100 ns, Leaving safepoint: 509900 ns, Total: 292785900 ns, Threads: 0 runnable, 152 total
[2026-12-12T13:43:20.625+0100][50.000s][safepoint   ] Safepoint "RedefineClasses", Time since last: 1 ns, Reaching safepoint: 1 ns, At safepoint: 1 ns, Leaving safepoint: 1 ns, Total: 100000000 ns, Threads: 0 runnable, 152 total
[2026-12-12T13:43:30.625+0100][60.000s][gc          ] GC(3) Pause Young (Normal) (G1 Evacuation Pause) 8M->7M(264M) 4.154ms
[2026-12-12T13:43:30.625+0100][60.000s][safepoint   ] Safepoint "G1CollectForAllocation", Time since last: 1 ns, Reaching safepoint: 1 ns, At safepoint: 1 ns, Leaving safepoint: 1 ns, Total: 5000000 ns, Threads: 0 runnable, 152 total
"""


class SafepointsTest(unittest.TestCase):
    def setUp(self):
        fd, self.path = tempfile.mkstemp(suffix=".log")
        with os.fdopen(fd, "w") as f:
            f.write(LOG)

    def tearDown(self):
        os.remove(self.path)

    def test_split(self):
        before, after = safepoints.tally(self.path, 30)
        self.assertEqual(before, {"RedefineClasses": (1, 292.7859, 292.7859)})
        self.assertEqual(after, {"RedefineClasses": (1, 100.0, 100.0), "G1CollectForAllocation": (1, 5.0, 5.0)})

    def test_no_split_is_whole_file(self):
        whole, after = safepoints.tally(self.path, None)
        self.assertEqual(whole["RedefineClasses"], (2, 392.7859, 292.7859))
        self.assertEqual(after, {})


if __name__ == "__main__":
    unittest.main()
