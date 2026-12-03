package pzbutter;

import java.util.Arrays;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;

/** Loaded child-first by LuaSuperOpsTest, so it, Kahlua and LuaSuperOps are one loader's classes (and KahluaThread is the rewritten one). */
public final class LuaSuperOpsProbe {
    private static final long[] rows = new long[LuaSuperOps.N];
    private static long middle;

    private static Prototype compile(String src) throws java.io.IOException {
        java.io.Reader r = new java.io.StringReader(src);
        return org.luaj.kahluafork.compiler.LexState.compile(r.read(), r, "t", "t");
    }

    /** Result of running the chunk, with the rows in mask fused (0: not fused), the tracer and debug flags as given. */
    public static String run(String source, int mask, boolean tracing, boolean debug) throws Exception {
        J2SEPlatform platform = J2SEPlatform.getInstance();
        KahluaTable env = platform.newTable();
        se.krka.kahlua.stdlib.BaseLib.register(env);
        se.krka.kahlua.stdlib.CoroutineLib.register(platform, env);
        se.krka.kahlua.stdlib.StringLib.register(platform, env);
        Prototype p = compile(source);
        if (mask != 0) {
            LuaSuperOps.fuse(p, mask);
            tally(p);
        }
        KahluaThread th = new KahluaThread(platform, env);
        th.debugOwnerThread = Thread.currentThread();
        boolean tr = LuaLoadGate.tracing, dbg = zombie.core.Core.debug;
        LuaLoadGate.tracing = tracing;
        zombie.core.Core.debug = debug;
        try { return Arrays.deepToString(th.pcall(new LuaClosure(p, env), new Object[0])); }
        finally { LuaLoadGate.tracing = tr; zombie.core.Core.debug = dbg; }
    }

    /** The code words of the chunk's main function after fusing with mask. */
    public static int[] code(String source, int mask) throws Exception {
        Prototype p = compile(source);
        if (mask != 0) LuaSuperOps.fuse(p, mask);
        return p.code.clone();
    }

    /** Fused heads per row and jumps that land on the second word of a fused pair, over every chunk run with a mask so far. */
    public static long[] rows() { return rows.clone(); }
    public static long middle() { return middle; }

    private static void tally(Prototype p) {
        int[] c = p.code;
        for (int i = 0; i < c.length; i++) {
            int op = c[i] & 63;
            if (op >= LuaSuperOps.BASE) rows[op - LuaSuperOps.BASE]++;
            int o = LuaSuperOps.orig(c[i]) & 63;
            if (o == 22 || o == 31 || o == 32) {   // JMP, FORLOOP, FORPREP
                int target = i + 1 + (c[i] >>> 14) - 131071;
                if (target >= 1 && target < c.length && (c[target - 1] & 63) >= LuaSuperOps.BASE) middle++;
            }
        }
        if (p.prototypes != null) for (Prototype q : p.prototypes) tally(q);
    }
}
