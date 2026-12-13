import os
import tempfile
import unittest

import pzdir

VDF = '''"libraryfolders"
{
	"0"
	{
		"path"		"%s"
		"apps"		{ "228980"		"0" }
	}
	"1"
	{
		"path"		"%s"
		"apps"		{ "108600"		"0" }
	}
}
'''


class PzDirTest(unittest.TestCase):
    def test_library_with_the_manifest_wins(self):
        with tempfile.TemporaryDirectory() as t:
            a, b = os.path.join(t, "Steam"), os.path.join(t, "Samsung lib")   # a space in the path too
            os.makedirs(os.path.join(a, "steamapps"))
            os.makedirs(os.path.join(b, "steamapps"))
            open(os.path.join(b, "steamapps", "appmanifest_108600.acf"), "w").close()
            vdf = os.path.join(t, "libraryfolders.vdf")
            with open(vdf, "w") as f:
                f.write(VDF % (a, b))
            self.assertEqual(pzdir.library(vdf), b)
            self.assertEqual(pzdir.game(vdf), os.path.join(b, "steamapps", "common", "ProjectZomboid"))
            self.assertEqual(pzdir.workshop(vdf), os.path.join(b, "steamapps", "workshop", "content", "108600"))

    def test_not_installed_says_so(self):
        with tempfile.TemporaryDirectory() as t:
            vdf = os.path.join(t, "libraryfolders.vdf")
            with open(vdf, "w") as f:
                f.write(VDF % (t, t))
            with self.assertRaises(SystemExit):
                pzdir.library(vdf)


if __name__ == "__main__":
    unittest.main()
