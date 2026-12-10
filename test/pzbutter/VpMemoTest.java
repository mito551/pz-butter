package pzbutter;


import java.nio.file.Files;
import java.nio.file.Path;

final class VpMemoTest {
    static void run() throws Exception {
        Addons.VP.resetForTest();
        existingRemembered();
        missingNeverRemembered();
        keyNormalises();
        verifyEvery64th();
        System.out.println("MemoTest ok");
    }

    static void existingRemembered() throws Exception {
        Path d = Files.createTempDirectory("vpp");
        assert VpPatches.Memo.lookup(d) == null;
        VpPatches.Memo.store(d, d.toRealPath());
        assert VpPatches.Memo.lookup(d).equals(d.toRealPath());
    }

    static void missingNeverRemembered() throws Exception {
        Path d = Files.createTempDirectory("vpp").resolve("later");
        VpPatches.Memo.store(d, d);
        assert VpPatches.Memo.lookup(d) == null : "a missing path is not remembered";
        Files.createDirectory(d);
        assert VpPatches.Memo.lookup(d) == null : "the second call is still a miss";
        VpPatches.Memo.store(d, d.toRealPath());
        assert VpPatches.Memo.lookup(d) != null;
    }

    static void keyNormalises() throws Exception {
        Path base = Files.createTempDirectory("vpp");
        Files.createDirectories(base.resolve("a/c"));
        Files.createDirectories(base.resolve("a/b"));
        VpPatches.Memo.store(base.resolve("a/./b/../c"), base.resolve("a/c").toRealPath());
        assert VpPatches.Memo.lookup(base.resolve("a/c")).equals(base.resolve("a/c").toRealPath()) : "one entry for both spellings";
    }

    static void verifyEvery64th() throws Exception {
        Path d = Files.createTempDirectory("vpp");
        Path real = d.toRealPath();
        VpPatches.Memo.store(d, real);
        long before = VpPatches.Memo.differ();
        for (int i = 0; i < 63; i++) assert VpPatches.Memo.lookup(d) != null : "hit " + i;
        assert VpPatches.Memo.lookup(d) == null : "the 64th hit runs the original";
        VpPatches.Memo.store(d, real);
        assert VpPatches.Memo.differ() == before : "same answer: no difference";
        assert VpPatches.Memo.lookup(d) != null;
        for (int i = 0; i < 62; i++) VpPatches.Memo.lookup(d);
        assert VpPatches.Memo.lookup(d) == null;   // the next verify
        Path other = Files.createTempDirectory("vpp").toRealPath();
        VpPatches.Memo.store(d, other);
        assert VpPatches.Memo.differ() == before + 1 : "a difference is counted";
        assert VpPatches.Memo.lookup(d).equals(other) : "and the entry replaced";
    }

    private static String jarArg() { return System.getenv().getOrDefault("VPJAR", ""); }
}
