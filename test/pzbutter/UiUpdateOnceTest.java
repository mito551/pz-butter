package pzbutter;

/** uiUpdateOnce: the rewrite leaves one lookup, and fits together with the other rewrite of the same method in both orders. */
public final class UiUpdateOnceTest {
    private UiUpdateOnceTest() {}

    private static long looks(byte[] c) {
        return java.lang.classfile.ClassFile.of().parse(c).methods().stream().filter(m -> m.methodName().equalsString("update") && m.methodType().equalsString("()V"))
            .flatMap(m -> m.code().get().elementStream()).filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("tableget")).count();
    }

    public static void run() {
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] game = FastTest.bytes(FastTransform.UI_ELEMENT + ".class");
        assert looks(game) == 2 : "the game looks twice";
        byte[] once = UiUpdateOnce.rewrite(game, cl), both = FastTransform.uiElementUpdate(once, cl), other = UiUpdateOnce.rewrite(FastTransform.uiElementUpdate(game, cl), cl);
        for (byte[] c : new byte[][] {once, both, other}) assert c != null && looks(c) == 1 && FastTransform.verifyError(c, cl) == null : "one look, and the class is valid";
    }
}
