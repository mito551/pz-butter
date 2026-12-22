package pzbutter;

import java.io.File;
import java.nio.file.Files;
import java.util.Properties;

/** Plan 38 Task 6: lines of non-visible keys fold into the overrides line at every load. */
final class FoldTest {
    private FoldTest() {}

    static void run() throws Exception {
        assert !Keys.visible(Keys.BY_NAME.get("lightCheckFast")) && !Keys.retired(Keys.BY_NAME.get("lightCheckFast")) && Keys.retired(Keys.BY_NAME.get("renderLastFast"));
        Properties p = ResolveTest.props("lightCheckFast=true\nrenderLastFast=true\nfoo=1\n");
        Settings.fold(p);
        assert p.getProperty("overrides").equals("+lightCheckFast") : p;   // the retired part line is dropped
        assert !p.containsKey("renderLastFast") && !p.containsKey("lightCheckFast") && p.getProperty("foo").equals("1");
        p = ResolveTest.props("overrides=-lightCheckFast\nlightCheckFast=true\n");   // run.sh --props appends after a written file (Review Focus 2)
        Settings.fold(p);
        assert p.getProperty("overrides").equals("+lightCheckFast");
        p = ResolveTest.props("overrides=+lightCheckFast\nlightCheckFast=false\n");   // an appended default line wins too
        Settings.fold(p);
        assert p.getProperty("overrides").equals("");
        p = ResolveTest.props("defaultsRev=1\noverrides=+zombieAnimDistantSkip +lightCheckFast\n");
        Settings.fold(p); Settings.applyDefaultResets(p);                     // a rev-2 reset removes the id from overrides too
        assert p.getProperty("overrides").equals("+lightCheckFast") : p;
        // a load writes the file in its folded form, and loading it again changes no byte; unknown lines are dropped
        File f = SelfTest.writeRaw("enabled=true\nlightCheckFast=true\nrenderLastFast=true\nbakeFrameBudget=5\nnoSuchKey=1\n");
        Settings.load(f);
        String once = Files.readString(f.toPath(), java.nio.charset.StandardCharsets.ISO_8859_1);
        assert once.contains("\noverrides=+lightCheckFast\n") && !once.contains("noSuchKey") && !once.contains("\nrenderLastFast=") && !once.contains("\nbakeFrameBudget=");
        assert Settings.flag("lightCheckFast");
        Settings.load(f);
        assert once.equals(Files.readString(f.toPath(), java.nio.charset.StandardCharsets.ISO_8859_1));
        // add-on ids (sm.<id>) and values with a space stay lines; a visible key's overrides token moves to its line (review 2026-12-03)
        File g = SelfTest.writeRaw("enabled=true\nsm.ArmorFix=false\ndevNewSave=My World\noverrides=-treesInChunkTexture +lightCheckFast\nnoSuchKey=1\n");
        Settings.load(g);
        String t = Files.readString(g.toPath(), java.nio.charset.StandardCharsets.ISO_8859_1);
        assert t.contains("\nsm.ArmorFix=false\n") && t.contains("\ndevNewSave=My World\n") && !t.contains("noSuchKey") : t;
        assert t.contains("\ntreesInChunkTexture=false\n") && t.contains("\noverrides=+lightCheckFast\n") : t;
        assert Settings.text("devNewSave").equals("My World") && Settings.flag("lightCheckFast");
        Settings.load(g);
        assert t.equals(Files.readString(g.toPath(), java.nio.charset.StandardCharsets.ISO_8859_1)) : "second load rewrites nothing";
        SelfTest.load("enabled=true\n");
        System.out.println("[FoldTest] ok");
    }
}
