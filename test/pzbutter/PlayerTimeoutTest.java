package pzbutter;

import java.lang.classfile.ClassFile;

/** playerUpdateTimeoutSec: the time, and the rewrite. */
public final class PlayerTimeoutTest {
    private PlayerTimeoutTest() {}

    static void run() throws Exception {
        SelfTest.load("enabled=true\ndefaultsRev=15\n");
        assert PlayerTimeout.ms() == 30_000L : "the game's own time by default";
        try {
            Side.forTest(true, false);
            assert PlayerTimeout.ms() == 30_000L : "the game's own time by default on a server too";
            SelfTest.load("enabled=true\ndefaultsRev=15\nplayerUpdateTimeoutSec=75\n");
            assert PlayerTimeout.ms() == 75_000L : PlayerTimeout.ms();
        } finally { Side.resetForTest(); SelfTest.load("enabled=true\ndefaultsRev=15\n"); }
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = PlayerTimeout.rewrite(FastTest.bytes(PlayerTimeout.CLS + ".class"), cl);
        assert out != null && ClassFile.of().verify(out).isEmpty() : "the game class takes the new time";
        System.out.println("PlayerTimeoutTest ok");
    }
}
