package pzbutter;

import java.util.ConcurrentModificationException;

/** C-519: an interrupted walk over the sprites starts again; a lasting fault still comes out; the rewrite verifies. */
final class DepthSpritesTest {
    static void run() throws Exception {
        int[] n = {0};
        DepthSprites.untilDone(() -> { if (++n[0] < 4) throw new ConcurrentModificationException(); });
        check(n[0] == 4, "walked again until it got through: " + n[0]);
        n[0] = 0;
        DepthSprites.untilDone(() -> n[0]++);
        check(n[0] == 1, "one walk when nothing interferes");
        n[0] = 0;
        boolean threw = false;
        try { DepthSprites.untilDone(() -> { n[0]++; throw new ConcurrentModificationException(); }); } catch (ConcurrentModificationException e) { threw = true; }
        check(threw && n[0] == DepthSprites.TRIES, "gives up as the game does, after " + n[0]);
        n[0] = 0;
        threw = false;
        try { DepthSprites.untilDone(() -> { n[0]++; throw new IllegalStateException(); }); } catch (IllegalStateException e) { threw = true; }
        check(threw && n[0] == 1, "another fault is not repeated");

        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = DepthSprites.rewrite(FastTest.bytes(DepthSprites.OWNER + ".class"), l);
        check(out != null && FastTransform.verifyError(out, l) == null, "TileDepthTextureManager verifies");
        long direct = java.lang.classfile.ClassFile.of().parse(out).methods().stream().flatMap(x -> x.code().stream()).flatMap(c -> c.elementList().stream())
            .filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("initSprites") && i.type().equalsString("()V")
                && i.opcode() != java.lang.classfile.Opcode.INVOKESTATIC && !i.owner().asInternalName().equals("zombie/tileDepth/TileDepthTextures")).count();
        check(direct == 0, "both walks over the sprites are retried, direct calls left: " + direct);   // C-550
        check(DepthSprites.rewrite(out, l) == null, "twice");
        check(DepthSprites.rewrite(FastTest.bytes(LoaderWait.WORLD + ".class"), l) == null, "only its own class");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("DepthSpritesTest: " + what); }
}
