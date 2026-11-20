import vpp.perf.Memo;

import java.nio.file.Files;
import java.nio.file.Path;

public class MemoTest {
    public static void main(String[] args) throws Exception {
        existingRemembered();
        missingNeverRemembered();
        keyNormalises();
        verifyEvery64th();
        System.out.println("MemoTest ok");
    }

    static void existingRemembered() throws Exception {
        Path d = Files.createTempDirectory("vpp");
        assert Memo.lookup(d) == null;
        Memo.store(d, d.toRealPath());
        assert Memo.lookup(d).equals(d.toRealPath());
    }

    static void missingNeverRemembered() throws Exception {
        Path d = Files.createTempDirectory("vpp").resolve("later");
        Memo.store(d, d);
        assert Memo.lookup(d) == null : "a missing path is not remembered";
        Files.createDirectory(d);
        assert Memo.lookup(d) == null : "the second call is still a miss";
        Memo.store(d, d.toRealPath());
        assert Memo.lookup(d) != null;
    }

    static void keyNormalises() throws Exception {
        Path base = Files.createTempDirectory("vpp");
        Files.createDirectories(base.resolve("a/c"));
        Files.createDirectories(base.resolve("a/b"));
        Memo.store(base.resolve("a/./b/../c"), base.resolve("a/c").toRealPath());
        assert Memo.lookup(base.resolve("a/c")).equals(base.resolve("a/c").toRealPath()) : "one entry for both spellings";
    }

    static void verifyEvery64th() throws Exception {
        Path d = Files.createTempDirectory("vpp");
        Path real = d.toRealPath();
        Memo.store(d, real);
        long before = Memo.differ();
        for (int i = 0; i < 63; i++) assert Memo.lookup(d) != null : "hit " + i;
        assert Memo.lookup(d) == null : "the 64th hit runs the original";
        Memo.store(d, real);
        assert Memo.differ() == before : "same answer: no difference";
        assert Memo.lookup(d) != null;
        for (int i = 0; i < 62; i++) Memo.lookup(d);
        assert Memo.lookup(d) == null;   // the next verify
        Path other = Files.createTempDirectory("vpp").toRealPath();
        Memo.store(d, other);
        assert Memo.differ() == before + 1 : "a difference is counted";
        assert Memo.lookup(d).equals(other) : "and the entry replaced";
    }
}
