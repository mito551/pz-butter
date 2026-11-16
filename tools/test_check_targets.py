import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(__file__))

import check_targets as ct


class CheckTargetsTest(unittest.TestCase):
    def test_readTargetsDedupes(self):
        tsv = "A.B\tg.C\tm\tenter\tfalse\tk\nA.D\tg.C\tm\texit\tfalse\tk\nA.E\tg.F\tn\tskip\ttrue\tk\n"
        self.assertEqual(ct.read_targets(tsv), [("A.B", "g.C", "m"), ("A.E", "g.F", "n")])

    def test_changedDescriptorReported(self):
        cur = {("g.C", "m"): ["(I)V", "(J)V"]}
        pin = {("g.C", "m"): ["(I)V"]}
        lines = ct.diff_pins(cur, pin)
        self.assertEqual(len(lines), 1)
        self.assertTrue(lines[0].startswith("CHANGED g.C.m"))

    def test_sameIsQuiet(self):
        d = {("g.C", "m"): ["(I)V"]}
        self.assertEqual(ct.diff_pins(d, dict(d)), [])

    def test_descriptorsFromJavapListing(self):
        listing = "public void m(int);\n    descriptor: (I)V\npublic void m(long);\n    descriptor: (J)V\npublic void other();\n    descriptor: ()V\n"
        self.assertEqual(ct.descriptors(listing, "g.C", "m"), ["(I)V", "(J)V"])


if __name__ == "__main__":
    unittest.main()
