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
        int at = 0, begin = 0, emptied = 0, stock = 0;
        for (var m : cf.parse(out).methods()) if (m.code().isPresent()) for (var e : m.code().get()) if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) {
            if (i.owner().asInternalName().equals("pzbutter/LosColumns")) { if (i.name().equalsString("at")) at++; else if (i.name().equalsString("begin")) begin++; else emptied++; }
            if (i.owner().asInternalName().equals("zombie/network/ServerMap") && i.name().equalsString("getGridSquare")) stock++;
        }
        assert at == 1 && begin == 1 && emptied == 1 && stock == 0 : at + " " + begin + " " + emptied + " " + stock;

        boolean on = LosColumns.guard.on;
        var ppd = zombie.iso.LosUtil.cachedresults[0];
        ppd.checkSize();
        try {
            for (byte[][] c : ppd.cachedresults) for (byte[] r : c) java.util.Arrays.fill(r, (byte) 3);
            LosColumns.guard.on = false;
            assert LosColumns.emptied() == zombie.iso.LosUtil.sizeX && ppd.cachedresults[7][7][7] == 3 : "off: the game's own loop";
            LosColumns.guard.on = true;
            assert LosColumns.emptied() == 0;
            for (byte[][] c : ppd.cachedresults) for (byte[] r : c) for (byte v : r) assert v == 0;
        } finally { LosColumns.guard.on = on; for (byte[][] c : ppd.cachedresults) for (byte[] r : c) java.util.Arrays.fill(r, (byte) 0); }
    }
}
