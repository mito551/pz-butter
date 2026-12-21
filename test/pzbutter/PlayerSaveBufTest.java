package pzbutter;

import java.lang.classfile.ClassFile;
import java.nio.ByteBuffer;

/** playerSaveBuf: oracle (start size follows the largest save, capped, never below 32 KB; guard off stock) and probe (constructor rewrite verifies, once). */
public final class PlayerSaveBufTest {
    static void run() throws Exception {
        boolean was = PlayerSaveBuf.guard.on;
        PlayerSaveBuf.guard.on = true;
        try {
            PlayerSaveBuf.resetForTest();
            assert PlayerSaveBuf.start() == 32768;
            ByteBuffer bb = ByteBuffer.allocate(300_000); bb.position(260_000);
            assert PlayerSaveBuf.pos(bb) == 260_000 : "pos returns the position";
            assert PlayerSaveBuf.start() == PlayerSaveBuf.roundUp(260_001) : PlayerSaveBuf.start();
            assert PlayerSaveBuf.start() >= 260_001 : "no overflow retry for the same player";
            bb.position(100);
            PlayerSaveBuf.pos(bb);
            assert PlayerSaveBuf.start() >= 260_001 : "a smaller save does not shrink it";
            assert PlayerSaveBuf.roundUp(5_000_000) == PlayerSaveBuf.MAX : "capped at the game's own 1 MB";
            PlayerSaveBuf.guard.on = false;
            assert PlayerSaveBuf.start() == 32768 : "guard off: stock";
        } finally { PlayerSaveBuf.guard.on = was; PlayerSaveBuf.resetForTest(); }
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(PlayerSaveBuf.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = PlayerSaveBuf.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null : "anchors";
        int starts = 0, poses = 0;
        for (var mm : ClassFile.of().parse(out).methods()) if (mm.methodName().equalsString("<init>") && mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/PlayerSaveBuf")) {
                if (i.name().equalsString("start")) starts++; else if (i.name().equalsString("pos")) poses++;
            }
        assert starts == 1 && poses == 1 : starts + "," + poses;
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert PlayerSaveBuf.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        System.out.println("PlayerSaveBufTest ok");
    }
}
