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
        notLinuxInert();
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
        assert hit.equals(PathCase.fix(miss, true, same)) : PathCase.fix(miss, true, same);
        assert hit.equals(PathCase.fix(hit, true, same));
        // the game maps a lower-case relative name to the real file: that is not a miss, so the name is left as it is
        assert "media/mapped.xml".equals(PathCase.fix("media/mapped.xml", true, s -> hit));
        String gone = root.resolve("media/none.xml").toString();
        assert gone.equals(PathCase.fix(gone, true, same));
        assert PathCase.fix(null, true, same) == null;
    }

    static void notLinuxInert() throws Exception {
        String miss = root().resolve("media/animsets/player/walk.xml").toString();
        assert miss.equals(PathCase.fix(miss, false, s -> { throw new AssertionError("not asked off Linux"); }));
    }
}
