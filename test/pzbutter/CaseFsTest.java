package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;

/** C-319: case-insensitive fallback for a missing mod file on a case-sensitive file system. */
final class CaseFsTest {
    private CaseFsTest() {}

    static void run() throws Exception {
        if (CaseFs.WINDOWS) { System.out.println("[CaseFsTest] skipped on Windows"); return; }
        Path root = Files.createTempDirectory("casefs");
        try {
            Path dir = Files.createDirectories(root.resolve("Models/Smoltv"));
            Path png = Files.writeString(dir.resolve("smoltvnew.png"), "x");
            Files.writeString(dir.resolve("a.txt"), "1");
            Files.writeString(dir.resolve("A.txt"), "2");
            CaseFs.resetForTest();
            assert CaseFs.fix(png).equals(png) : "an existing file stays as it is";
            assert CaseFs.fix(dir.resolve("Smoltvnew.png")).equals(png) : "the file, found whatever its case";
            assert CaseFs.fix(root.resolve("models/SMOLTV/SMOLTVNEW.PNG")).equals(png) : "folders too";
            assert CaseFs.fix(dir.resolve("gone.png")).equals(dir.resolve("gone.png")) : "no match: unchanged";
            assert CaseFs.fix(dir.resolve("A.TXT")).equals(dir.resolve("A.TXT")) : "two entries that differ only in case: unchanged";
            assert CaseFs.fix(root.resolve("nodir/Smoltvnew.png")).equals(root.resolve("nodir/Smoltvnew.png")) : "missing folder: unchanged";
            assert CaseFs.fixed.get() == 2 : "two paths were changed: " + CaseFs.fixed.get();
            Addons.VP.refresh(false);
            assert CaseFs.inside(dir.resolve("Smoltvnew.png")).equals(dir.resolve("Smoltvnew.png")) : "off: the path as asked";
            Addons.VP.refresh(true);
            assert CaseFs.inside(dir.resolve("Smoltvnew.png")).equals(png) : "on: the real file";
        } finally {
            try (var w = Files.walk(root)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
            CaseFs.resetForTest();
        }
        System.out.println("[CaseFsTest] ok");
    }
}
