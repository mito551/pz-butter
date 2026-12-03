package pzbutter;

import java.io.File;
import java.nio.file.Files;
import java.util.Properties;

/** Plan 38 Task 6: lines of non-visible keys fold into the overrides line at every load. */
final class FoldTest {
    private FoldTest() {}

    static void run() throws Exception {
        assert !Keys.visible(Keys.BY_NAME.get("cutawayFast")) && !Keys.visible(Keys.BY_NAME.get("bakeFrameBudget"));
        Properties p = ResolveTest.props("cutawayFast=true\nbakeFrameBudget=8\nluaRawgetFast=false\nfoo=1\n");
        Settings.fold(p);
        assert p.getProperty("overrides").equals("+cutawayFast") : p;   // 8 and false equal the defaults: not written (Review Focus 1)
        assert !p.containsKey("cutawayFast") && p.getProperty("foo").equals("1");
        p = ResolveTest.props("overrides=-cutawayFast\ncutawayFast=true\n");   // run.sh --props appends after a written file (Review Focus 2)
        Settings.fold(p);
        assert p.getProperty("overrides").equals("+cutawayFast");
        p = ResolveTest.props("overrides=+cutawayFast\ncutawayFast=false\n");   // an appended default line wins too
        Settings.fold(p);
        assert p.getProperty("overrides").equals("");
        p = ResolveTest.props("defaultsRev=1\noverrides=+zombieAnimDistantSkip +cutawayFast\n");
        Settings.fold(p); Settings.applyDefaultResets(p);                     // a rev-2 reset removes the id from overrides too
        assert p.getProperty("overrides").equals("+cutawayFast") : p;
        // a load writes the file in its folded form, and loading it again changes no byte; unknown lines are dropped
        File f = SelfTest.write("enabled=true\ncutawayFast=true\nbakeFrameBudget=5\nnoSuchKey=1\n");
        Settings.load(f);
        String once = Files.readString(f.toPath(), java.nio.charset.StandardCharsets.ISO_8859_1);
        assert once.contains("\noverrides=bakeFrameBudget=5 +cutawayFast\n") && !once.contains("noSuchKey") && !once.contains("\ncutawayFast=");
        assert Settings.flag("cutawayFast") && Settings.num("bakeFrameBudget") == 5;
        Settings.load(f);
        assert once.equals(Files.readString(f.toPath(), java.nio.charset.StandardCharsets.ISO_8859_1));
        Settings.load(SelfTest.write("enabled=true\n"));
        System.out.println("[FoldTest] ok");
    }
}
