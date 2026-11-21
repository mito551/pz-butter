import os
import re
import sys
import unittest

sys.path.insert(0, os.path.dirname(__file__))
import featmatrix as fm

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TSV = os.path.join(ROOT, "tools", "featmatrix.tsv")
KEYS_JAVA = os.path.join(ROOT, "src", "pzbutter", "Keys.java")
MODS = os.path.join(ROOT, "mod")


class FeatMatrix(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rows = fm.load(TSV)
        cls.keys = fm.java_keys(KEYS_JAVA)
        cls.mods = fm.shipped_mods(MODS)

    def test_every_key_listed(self):
        self.assertEqual([e for e in fm.validate(self.rows, self.keys, self.mods) if e.startswith("key ")], [])

    def test_every_shipped_mod_listed(self):
        self.assertEqual([e for e in fm.validate(self.rows, self.keys, self.mods) if e.startswith("mod ")], [])

    def test_scenes_valid(self):
        self.assertEqual([e for e in fm.validate(self.rows, self.keys, self.mods) if e.startswith("scenes ")], [])

    def test_parents_exist(self):
        self.assertEqual([e for e in fm.validate(self.rows, self.keys, self.mods) if e.startswith("parent ")], [])

    def test_whole_matrix_valid(self):
        self.assertEqual(fm.validate(self.rows, self.keys, self.mods), [])

    def test_validate_catches(self):
        def row(i, scenes="S3", sub=""):
            return dict(id=i, kind="perf", keys_on=f"{i}=true", parents="", **{"class": "x"},
                        scenes=scenes, list="bare", save="", pzo="none", notes=sub)
        rows = [row("a"), row("a"), row("b", scenes="S99")]
        errs = fm.validate(rows, ["a", "b", "c"], [])
        self.assertEqual(sum(e.startswith("id ") for e in errs), 1)      # duplicate id
        self.assertEqual(sum(e.startswith("scenes ") for e in errs), 1)  # unknown scene
        self.assertEqual(sum(e.startswith("key ") for e in errs), 1)     # c is not listed
        rows2 = [row("a", sub="sub-keys: c"), row("b")]
        self.assertEqual(fm.validate(rows2, ["a", "b", "c"], []), [])    # sub-key covers c


if __name__ == "__main__":
    unittest.main()
