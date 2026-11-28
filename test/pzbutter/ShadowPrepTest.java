package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;

final class ShadowPrepTest {
    static void run() {
        rewriteAddsTheEarlyReturn();
        storedAnswerIsServedOnlyWhileItHolds();
    }

    private static void rewriteAddsTheEarlyReturn() {
        byte[] stock = FastTest.bytes("zombie/characters/IsoGameCharacter.class");
        ClassLoader l = ClassLoader.getSystemClassLoader();
        boolean was = ShadowPrep.guard.on;
        byte[] out = ShadowPrep.rewrite(stock, l);
        ShadowPrep.guard.on = was;
        check(out != null, "the installed game has the method");
        check(FastTransform.verifyError(out, l) == null, "rewritten class verifies: " + FastTransform.verifyError(out, l));
        int serves = 0, shadowMethods = 0;
        for (var m : ClassFile.of().parse(out).methods()) {
            if (m.methodName().equalsString("calculateShadowParams")) shadowMethods++;
            for (var e : m.code().map(c -> c.elementList()).orElse(java.util.List.of()))
                if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/ShadowPrep")) {
                    serves++;
                    check(m.methodType().stringValue().startsWith("(Lzombie/iso/objects/ShadowParams;)"), "only the instance method");
                }
        }
        check(shadowMethods == 2 && serves == 1, "one hook, " + serves);
        check(ShadowPrep.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
    }

    private static void storedAnswerIsServedOnlyWhileItHolds() {
        boolean was = ShadowPrep.guard.on;
        ShadowPrep.guard.on = true;
        try {
            Object a = new Object(), b = new Object();
            float[] out = new float[3];
            check(!ShadowPrep.lookup(a, 1f, out), "nothing stored");
            ShadowPrep.store(a, 1f, 0.5f, 1.5f, 2.5f);
            check(ShadowPrep.lookup(a, 1f, out) && out[0] == 0.5f && out[1] == 1.5f && out[2] == 2.5f, "served as stored");
            check(!ShadowPrep.lookup(a, 1.0001f, out), "the player turned since: stock computes");
            check(!ShadowPrep.lookup(b, 1f, out), "another player");
            AnimBatch.begin();   // the next frame's update starts
            check(!ShadowPrep.lookup(a, 1f, out), "last frame's answer is not served");
            ShadowPrep.store(a, 2f, 3f, 4f, 5f);
            check(ShadowPrep.lookup(a, 2f, out) && out[0] == 3f, "stored again this frame");
            ShadowPrep.guard.on = false;
            check(!ShadowPrep.lookup(a, 2f, out), "off");
        } finally {
            ShadowPrep.guard.on = was;
            AnimBatch.flush();
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("ShadowPrepTest: " + what);
    }
}
