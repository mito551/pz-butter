package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.Random;

/** basementsFast: oracle (contains = list.contains; candidates = the overlapping placements in list order) and probe (no scan; the class rewrite verifies). */
public final class BasementsFastTest {
    static void run() throws Exception {
        containsMatchesList();
        candidatesMatchStockOverlap();
        rewriteShape();
        System.out.println("BasementsFastTest ok");
    }

    static void containsMatchesList() {
        BasementsFast.guard.on = true;
        Object[] defs = new Object[200];
        for (int i = 0; i < defs.length; i++) defs[i] = new Object();
        ArrayList<Object> list = new ArrayList<>();
        for (int i = 0; i < 50; i++) list.add(defs[i]);
        BasementsFast.resetContains();
        for (int round = 0; round < 3; round++)
            for (Object d : defs) {
                boolean has = BasementsFast.contains(list, d);
                assert has == list.contains(d);
                if (!has) list.add(d);
            }
        list.remove(5);   // a change the caller did not announce: the size check rebuilds
        assert BasementsFast.contains(list, defs[5]) == list.contains(defs[5]);
        BasementsFast.guard.on = false;
    }

    record P(int x, int y, int w, int h) {}

    static void candidatesMatchStockOverlap() {
        Random r = new Random(5);
        ArrayList<P> list = new ArrayList<>();
        for (int i = 0; i < 400; i++) list.add(new P(r.nextInt(600) - 100, r.nextInt(600) - 100, r.nextInt(40), r.nextInt(40)));
        BasementsFast.build(list, p -> ((P) p).x(), p -> ((P) p).y(), p -> ((P) p).w(), p -> ((P) p).h());
        int checked = 0;
        for (int wx = -20; wx < 80; wx++) for (int wy = -20; wy < 80; wy++) {
            var want = new ArrayList<P>();
            for (P p : list) if (p.x() + p.w() + 1 > wx * 8 && p.x() < wx * 8 + 8 && p.y() + p.h() + 1 > wy * 8 && p.y() < wy * 8 + 8) want.add(p);   // chunkOverlaps with w+1, h+1
            assert BasementsFast.at(wx, wy).equals(want) : wx + "," + wy;
            checked += BasementsFast.at(wx, wy).size();
        }
        assert checked > 0;
    }

    static void rewriteShape() throws Exception {
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(BasementsFast.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = BasementsFast.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null;
        int cand = 0, cont = 0, reset = 0, changed = 0, buf = 0;
        for (var mm : ClassFile.of().parse(out).methods()) if (mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i) {
                String n = i.name().stringValue();
                if (i.owner().asInternalName().equals("pzbutter/BasementsFast")) {
                    switch (n) { case "candidates" -> cand++; case "contains" -> cont++; case "resetContains" -> reset++; case "changed" -> changed++; default -> { } }
                }
                if (i.owner().asInternalName().equals("pzbutter/RegionWorkerFast")) buf++;
                assert !(i.owner().asInternalName().equals("java/util/ArrayList") && n.equals("contains"));
            }
        assert cand >= 2 && cont == 1 && reset == 1 && changed >= 4 && buf >= 2 : cand + "/" + cont + "/" + reset + "/" + changed + "/" + buf;
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert BasementsFast.rewrite(out, ClassLoader.getSystemClassLoader()) == null;
    }
}
