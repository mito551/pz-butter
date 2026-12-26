package pzbutter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.UnaryOperator;

/** xmlPathCase (Plan 35 Task 4), on a temp tree root/media/AnimSets/Player/Walk.XML. */
final class PathCaseTest {
    static void run() throws Exception {
        exactHit();
        caseHit();
        ambiguousFails();
        noMediaFails();
        dotDotConfined();
        directoryNotAccepted();
        hookReplacesOnlyAMiss();
        blockedModStaysStock();
        lowerCasedModFolder();
    }

    private static Path root() throws IOException {
        Path root = Files.createTempDirectory("pzbpath");
        Files.createDirectories(root.resolve("media/AnimSets/Player"));
        Files.writeString(root.resolve("media/AnimSets/Player/Walk.XML"), "<a/>");
        return root;
    }

    static void exactHit() throws Exception {
        Path root = root(), file = root.resolve("media/AnimSets/Player/Walk.XML");
        String before = PathCase.stats();
        assert file.equals(PathCase.resolve(file));
        assert !before.equals(PathCase.stats()) && PathCase.stats().contains("exact ") : PathCase.stats();
    }

    static void caseHit() throws Exception {
        Path root = root();
        Path got = PathCase.resolve(root.resolve("media/animsets/player/walk.xml"));
        assert root.resolve("media/AnimSets/Player/Walk.XML").equals(got) : got;
    }

    static void ambiguousFails() throws Exception {
        Path root = root();
        Files.writeString(root.resolve("media/AnimSets/Player/walk.xml"), "<b/>");
        assert PathCase.resolve(root.resolve("media/AnimSets/Player/walk.Xml")) == null;
    }

    static void noMediaFails() throws Exception {
        Path root = Files.createTempDirectory("pzbpath");
        Files.writeString(root.resolve("Walk.xml"), "<a/>");
        assert PathCase.resolve(root.resolve("walk.xml")) == null;
    }

    static void dotDotConfined() throws Exception {
        Path root = root();
        Files.writeString(root.resolve("outside.xml"), "<a/>");
        assert PathCase.resolve(root.resolve("media/AnimSets/../../Outside.xml")) == null;
    }

    static void directoryNotAccepted() throws Exception {
        assert PathCase.resolve(root().resolve("media/animsets/player")) == null;
    }

    static void hookReplacesOnlyAMiss() throws Exception {
        Path root = root();
        String miss = root.resolve("media/animsets/player/walk.xml").toString(), hit = root.resolve("media/AnimSets/Player/Walk.XML").toString();
        UnaryOperator<String> same = s -> s;
        assert hit.equals(PathCase.fix(hit, "walk.xml", miss, same)) : PathCase.fix(hit, "walk.xml", miss, same);
        assert hit.equals(PathCase.fix(hit, "Walk.XML", hit, same));
        // the game maps a lower-case relative name to the real file: that is not a miss, so the name is left as it is
        assert "media/mapped.xml".equals(PathCase.fix("media/Other.xml", "Mapped.xml", "media/mapped.xml", s -> hit));
        String gone = root.resolve("media/none.xml").toString();
        assert gone.equals(PathCase.fix(root.resolve("media/a.xml").toString(), "none.xml", gone, same));
        assert PathCase.fix(hit, null, null, same) == null;
    }

    static void blockedModStaysStock() throws Exception {
        for (String mod : new String[] {"GunsOfMarz", "MarzGuns", "HBAmmoCraft", "HBTacReload", "HBVCEFb42", "zHBVCEF"}) {
            Path dir = root().resolve(mod).resolve("media/scripts");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("Foo.txt"), "");
            String miss = dir.resolve("foo.txt").toString();
            assert miss.equals(PathCase.fix(dir.resolve("a.txt").toString(), "foo.txt", miss, s -> s)) : mod;
        }
    }

    /** A Linux server: the game's path has the mod's own folder in lower case too, so nothing on the way to the file exists. */
    static void lowerCasedModFolder() throws Exception {
        Path dir = Files.createTempDirectory("pzbpath").resolve("mods/HorseMod/42/media/AnimSets/player/ext");
        Files.createDirectories(dir);
        String base = Files.writeString(dir.resolve("Horse_Ext01.xml"), "<a/>").toString(), src = dir.resolve("Horse_Cough.xml").toString();
        String stock = base.replace(dir.toString(), dir.toString().replace("HorseMod", "horsemod").replace("AnimSets", "animsets")).replace("Horse_Ext01", "horse_ext01");
        assert !Files.exists(Path.of(stock)) : stock;
        assert base.equals(PathCase.fix(src, "Horse_Ext01.xml", stock, s -> s)) : "the name as written";
        assert base.equals(PathCase.fix(src, "horse_ext01.xml", stock, s -> s)) : "and in the wrong case";
    }
}
