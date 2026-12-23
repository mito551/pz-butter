package pzbutter;

/** serverLosFast: the LOS thread's one lookup goes through LosColumns, once, and the class verifies. */
public final class LosColumnsTest {
    private LosColumnsTest() {}

    public static void run() throws Exception {
        ClassLoader cl = LosColumnsTest.class.getClassLoader();
        byte[] out = LosColumns.rewrite(cl.getResourceAsStream(LosColumns.CLS + ".class").readAllBytes(), cl);
        assert out != null;
        var cf = FastTransform.classFile(cl);
        assert cf.verify(out).isEmpty() : cf.verify(out).toString();
        int at = 0, begin = 0, stock = 0;
        for (var m : cf.parse(out).methods()) if (m.code().isPresent()) for (var e : m.code().get()) if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) {
            if (i.owner().asInternalName().equals("pzbutter/LosColumns")) { if (i.name().equalsString("at")) at++; else begin++; }
            if (i.owner().asInternalName().equals("zombie/network/ServerMap") && i.name().equalsString("getGridSquare")) stock++;
        }
        assert at == 1 && begin == 1 && stock == 0 : at + " " + begin + " " + stock;
    }
}
