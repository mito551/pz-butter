package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.Random;

/** serverTickFast + metaEntitySaveSec: oracle (cell membership equals ArrayList.contains; stock period at 1) and probe (the class loses both stock spots). */
public final class ServerTickFastTest {
    static final class Cell {}

    static void run() throws Exception {
        boolean was = ServerTickFast.guard.on;
        ServerTickFast.guard.on = true;
        try {
            Random r = new Random(9);
            ArrayList<Object> list = new ArrayList<>();
            ArrayList<Cell> all = new ArrayList<>();
            for (int i = 0; i < 200; i++) all.add(new Cell());
            for (int step = 0; step < 10_000; step++) {
                Cell c = all.get(r.nextInt(all.size()));
                switch (r.nextInt(3)) { case 0 -> { if (!list.contains(c)) list.add(c); } case 1 -> list.remove(c); default -> { if (r.nextInt(50) == 0) list.clear(); } }
                Cell q = all.get(r.nextInt(all.size()));
                assert ServerTickFast.hasCell(list, q) == list.contains(q) : "step " + step;
            }
        } finally { ServerTickFast.guard.on = was; }
        Settings.load(SelfTest.write("enabled=true\ndefaultsRev=10\n"));
        assert ServerTickFast.metaMs() == 1000L : "stock period";
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(ServerTickFast.MAP + ".class")) { in = s.readAllBytes(); }
        byte[] a = ServerTickFast.rewriteContains(in, ClassLoader.getSystemClassLoader());
        assert a != null && ClassFile.of().verify(a).isEmpty() : ClassFile.of().verify(a);
        RewritesSwapTest.assertMismatch(() -> ServerTickFast.rewriteContains(a, ClassLoader.getSystemClassLoader()), "found 0");   // already rewritten
        byte[] b = ServerTickFast.rewriteSave(in, ClassLoader.getSystemClassLoader());
        assert b != null && ClassFile.of().verify(b).isEmpty() : ClassFile.of().verify(b);
        assert ServerTickFast.rewriteSave(b, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        byte[] both = ServerTickFast.rewriteSave(a, ClassLoader.getSystemClassLoader());
        assert both != null : "the two rewrites stack";
        RewritesSwapTest.assertMismatch(() -> ServerTickFast.rewriteContains(both, ClassLoader.getSystemClassLoader()), "found 0");
        int mine = 0;
        for (var mm : ClassFile.of().parse(both).methods()) if (mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/ServerTickFast")) mine++;
        assert mine == 3 : mine;   // two hasCell + metaMs
        System.out.println("ServerTickFastTest ok");
    }
}
