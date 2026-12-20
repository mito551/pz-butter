import unittest
import compat_runtime as c

SIDES = {"assets": "LUGLI", "finditem": "PZB", "logo": "OFF"}


class CompatRuntime(unittest.TestCase):
    def test_clean_run_passes(self):
        con = "[FastLoading/assets] ok, x\n[FastLoading/finditem] off.\n[PZButter] lugliCoord: fl; Lugli parts off: fastloading.finditem\n"
        f, w = c.check(con, SIDES)
        self.assertEqual(f, [], f)

    def test_lugli_part_stood_aside_fails(self):
        f, _ = c.check("[FastLoading/assets] off.\n[FastLoading/finditem] off.\nLugli parts off: fastloading.finditem\n", SIDES)
        self.assertTrue(any("assets" in x for x in f), f)

    def test_pzb_part_still_run_by_lugli_fails(self):
        f, _ = c.check("[FastLoading/assets] ok\n[FastLoading/finditem] ok, 5 lookups\n", SIDES)
        self.assertTrue(any("finditem" in x for x in f), f)

    def test_guard_trip_and_own_transform_error_fail(self):
        f, w = c.check("[FastLoading/assets] ok\nluaJit off after repeated failures: x\n[ZB] [!] ERROR transforming pzbutter.Foo: y\n"
                       "[ZB] [!] ERROR transforming viewpoint.interact.LootTargets: z\n[ZB] [!] ERROR transforming other.Mod: z\n", SIDES)
        self.assertEqual(len(f), 2, f)
        self.assertEqual([x for x in w if "transform error" in x], ["ZombieBuddy transform error on other.Mod (not in the known baseline)"], w)   # the baseline class is silent

    def test_part_ok_alone_but_not_with_both_fails(self):
        f, _ = c.check("[FastLoading/assets] off.\n", SIDES, alone_console="[FastLoading/assets] ok\n")
        self.assertTrue(any("ok with Lugli alone" in x for x in f), f)

    def test_real_table_has_all_three_sides(self):
        self.assertEqual({"LUGLI", "PZB", "OFF"}, set(c.table_sides().values()))

    def test_real_table_has_every_row(self):
        sides = c.table_sides()
        self.assertEqual(27, len(sides), sorted(sides))   # the cluster rows (assets) and the multi-line row (dxtprep) included
        self.assertIn("assets", sides)
        self.assertIn("dxtprep", sides)


if __name__ == "__main__":
    unittest.main()
