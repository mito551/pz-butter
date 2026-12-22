package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.Random;

/** mpZombieParseFast: oracle (same answer as ArrayList.contains through adds, removes and shifts) and probe (the hit path scans nothing; the classes lose their stock call). */
public final class ZombieParseFastTest {
    static final class Z {}

    static final class Counting extends ArrayList<Object> {
        int scans;
        @Override public boolean contains(Object o) { scans++; return super.contains(o); }
        @Override public int indexOf(Object o) { scans++; return super.indexOf(o); }
    }

    static void run() throws Exception {
        boolean was = ZombieParseFast.guard.on;
        ZombieParseFast.guard.on = true;
        try {
            Random r = new Random(5);
            ArrayList<Object> list = new ArrayList<>();
            ArrayList<Z> all = new ArrayList<>();
            for (int i = 0; i < 400; i++) all.add(new Z());
            for (int step = 0; step < 20_000; step++) {
                Z z = all.get(r.nextInt(all.size()));
                switch (r.nextInt(4)) {
                    case 0 -> { if (!list.contains(z)) list.add(z); }
                    case 1 -> list.remove(z);
                    case 2 -> { if (!list.isEmpty()) list.remove(r.nextInt(list.size())); }
                    default -> { }
                }
                Z q = all.get(r.nextInt(all.size()));
                assert ZombieParseFast.has(list, q) == list.contains(q) : "step " + step;
            }
            ZombieParseFast.clear();
            Counting c = new Counting();
            for (int i = 0; i < 5000; i++) c.add(new Z());
            Object last = c.get(4999);
            assert ZombieParseFast.has(c, last);
            int after = c.scans;
            for (int i = 0; i < 1000; i++) assert ZombieParseFast.has(c, last);
            assert c.scans == after : "the hit path scans nothing";
            c.remove(0);   // everything shifts: the hint is stale, the answer is still right
            assert ZombieParseFast.has(c, last) && !ZombieParseFast.has(c, new Z());
            ZombieParseFast.guard.on = false;
            assert ZombieParseFast.has(c, last) : "guard off: stock contains";
        } finally { ZombieParseFast.guard.on = was; ZombieParseFast.clear(); }
        for (String cls : ZombieParseFast.CLASSES) {
            byte[] in;
            try (var s = ClassLoader.getSystemResourceAsStream(cls + ".class")) { in = s.readAllBytes(); }
            byte[] out = ZombieParseFast.rewrite(in, ClassLoader.getSystemClassLoader(), cls);
            assert out != null : cls;
            int mine = 0;
            for (var mm : ClassFile.of().parse(out).methods()) if (mm.methodName().equalsString("parseZombie"))
                for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/ZombieParseFast")) mine++;
            assert mine == 1 : mine;
            assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
            RewritesSwapTest.assertMismatch(() -> ZombieParseFast.rewrite(out, ClassLoader.getSystemClassLoader(), cls), "found 0");   // already rewritten
        }
        System.out.println("ZombieParseFastTest ok");
    }
}
