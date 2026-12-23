import os, tempfile, unittest
import devsplit as d

KEYS = '''package pzbutter;
final class Keys {
    static void reg() {
        r.key("devFoo", FLAG, "false", CLIENT, false, "DEV DEV", "devFoo: x");
        r.key("devKept", FLAG, "false", CLIENT, false, "DEV DEV", "devKept: x");
        // quotes "devFoo" and key devFoo in a comment
        r.key("foo", FLAG, "true", CLIENT, false, "FRAME SPEEDUP unsafe", "foo: x");
    }
}
'''
TSV = "devFoo\tFLAG\tfalse\tCLIENT\tfalse\tDEV\tDEV\tpart\t\tfalse\t\t0\t0\t0\ndevKept\tFLAG\tfalse\tCLIENT\tfalse\tDEV\tDEV\tpart\t\tfalse\t\t0\t0\t0\nfoo\tFLAG\ttrue\tCLIENT\tfalse\tFRAME\tSPEEDUP\tpart\t\ttrue\t\t0\t0\t0\n"


def run(manifest, other=None, tsv=TSV):
    """devsplit on a tiny tree: (exit code or 0, the lean Keys.java text)."""
    with tempfile.TemporaryDirectory() as t:
        src = os.path.join(t, "src", "pzbutter"); os.makedirs(src)
        open(os.path.join(src, "Keys.java"), "w").write(KEYS)
        if other: open(os.path.join(src, "Other.java"), "w").write(other)
        man = os.path.join(t, "m.txt"); open(man, "w").write(manifest)
        tsvp = os.path.join(t, "keys.tsv"); open(tsvp, "w").write(tsv)
        out = os.path.join(t, "out")
        try:
            d.main(os.path.join(t, "src"), out, man, tsvp); code = 0
        except SystemExit as e:
            code = e.code if isinstance(e.code, int) else 1
        keys = os.path.join(out, "pzbutter", "Keys.java")
        return code, open(keys).read() if os.path.exists(keys) else ""


class DevSplit(unittest.TestCase):
    def test_good_manifest_strips_the_key_and_keeps_the_other(self):
        code, keys = run("key devFoo\nkeep devKept\n")
        self.assertEqual(code, 0)
        self.assertNotIn('r.key("devFoo"', keys)
        self.assertIn('r.key("devKept"', keys)

    def test_comment_quoting_a_stripped_key_is_not_a_leftover(self):
        code, keys = run("key devFoo\nkeep devKept\n")
        self.assertEqual(code, 0)
        self.assertIn('// quotes "devFoo"', keys)

    def test_dead_manifest_key_fails(self):
        code, _ = run("key devFoo\nkey nosuchkey\nkeep devKept\n")
        self.assertNotEqual(code, 0)

    def test_unaccounted_dev_key_fails(self):
        code, _ = run("key devFoo\n")   # devKept is Kind.DEV and in neither list
        self.assertNotEqual(code, 0)

    def test_stripped_key_named_in_code_fails(self):
        code, _ = run("key devFoo\nkeep devKept\n", other='package pzbutter;\nfinal class Other { String s = "devFoo"; }\n')
        self.assertNotEqual(code, 0)

    def test_key_in_a_list_with_bars_is_stripped(self):
        code, _ = run("key devFoo\nkeep devKept\n", other='package pzbutter;\nfinal class Other { String s = "devFoo|foo", t = "foo|devFoo"; }\n')
        self.assertEqual(code, 0)

    def test_hook_left_without_a_key_fails(self):
        code, _ = run("key devFoo\nkeep devKept\n", other='package pzbutter;\nfinal class Other {\n    @Uses({"devFoo"})\n    static class H {}\n}\n')
        self.assertNotEqual(code, 0)

    def test_key_and_keep_together_fail(self):
        code, _ = run("key devFoo\nkeep devFoo\nkeep devKept\n")
        self.assertNotEqual(code, 0)


if __name__ == "__main__":
    unittest.main()
