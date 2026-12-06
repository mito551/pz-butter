package pzbutter;


import java.nio.file.Files;
import java.nio.file.Path;

final class VpMemoTest {
    static void run() throws Exception {
        VpGateConfig.CFG.resetForTest();
        existingRemembered();
        missingNeverRemembered();
        keyNormalises();
        verifyEvery64th();
        System.out.println("MemoTest ok");
    }

    static void existingRemembered() throws Exception {
        Path d = Files.createTempDirectory("vpp");
        assert VpMemo.lookup(d) == null;
        VpMemo.store(d, d.toRealPath());
        assert VpMemo.lookup(d).equals(d.toRealPath());
    }

    static void missingNeverRemembered() throws Exception {
        Path d = Files.createTempDirectory("vpp").resolve("later");
        VpMemo.store(d, d);
        assert VpMemo.lookup(d) == null : "a missing path is not remembered";
        Files.createDirectory(d);
        assert VpMemo.lookup(d) == null : "the second call is still a miss";
        VpMemo.store(d, d.toRealPath());
        assert VpMemo.lookup(d) != null;
    }

    static void keyNormalises() throws Exception {
        Path base = Files.createTempDirectory("vpp");
        Files.createDirectories(base.resolve("a/c"));
        Files.createDirectories(base.resolve("a/b"));
        VpMemo.store(base.resolve("a/./b/../c"), base.resolve("a/c").toRealPath());
        assert VpMemo.lookup(base.resolve("a/c")).equals(base.resolve("a/c").toRealPath()) : "one entry for both spellings";
    }

    static void verifyEvery64th() throws Exception {
        Path d = Files.createTempDirectory("vpp");
        Path real = d.toRealPath();
        VpMemo.store(d, real);
        long before = VpMemo.differ();
        for (int i = 0; i < 63; i++) assert VpMemo.lookup(d) != null : "hit " + i;
        assert VpMemo.lookup(d) == null : "the 64th hit runs the original";
        VpMemo.store(d, real);
        assert VpMemo.differ() == before : "same answer: no difference";
        assert VpMemo.lookup(d) != null;
        for (int i = 0; i < 62; i++) VpMemo.lookup(d);
        assert VpMemo.lookup(d) == null;   // the next verify
        Path other = Files.createTempDirectory("vpp").toRealPath();
        VpMemo.store(d, other);
        assert VpMemo.differ() == before + 1 : "a difference is counted";
        assert VpMemo.lookup(d).equals(other) : "and the entry replaced";
    }

    private static String jarArg() { return System.getenv().getOrDefault("VPJAR", ""); }
}
