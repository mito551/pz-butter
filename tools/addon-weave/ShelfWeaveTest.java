package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;


/** The gate's rule, then the advice woven by the real ZombieBuddy onto the installed target jar (agent self-attach). */
final class ShelfWeaveTest {
    public static void main(String[] args) throws Throwable {
        rule();
        cull();
        weaves();
        System.out.println("ShelfWeaveTest ok");
    }

    static void rule() {
        assert !ShelfCheckGate.skip() : "the first call runs";
        assert ShelfCheckGate.skip() : "nothing changed: skipped";
        ShelfCheckGate.mark();
        assert !ShelfCheckGate.skip() && ShelfCheckGate.skip() : "a change runs it once";
        long was = ShelfCheckGate.ran;
        long start = System.nanoTime();
        while (System.nanoTime() - start < 2_050_000_000L) Thread.onSpinWait();
        assert !ShelfCheckGate.skip() && ShelfCheckGate.ran == was + 1 : "the backstop runs it after 2 s";
    }

    /** The size-over-distance test: a piece 10 cm wide at 20 m is 0.005; at threshold 0.004 it stays, at 0.006 it goes. Off by default. */
    static void cull() throws Throwable {
        assert ShelfCullGate.THRESHOLD == 0f : "held: no threshold property, no drops";
        assert !ShelfCullGate.tooSmallForTest(0.004f, 20, 0, 0, 0.1f, 0, 0);
        assert ShelfCullGate.tooSmallForTest(0.006f, 20, 0, 0, 0.1f, 0, 0);
        assert ShelfCullGate.drop(new Object(), new org.joml.Matrix4f()) == -1 : "off: the add runs";
    }

    static void weaves() throws Throwable {
        java.lang.reflect.Field g = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        g.setAccessible(true);
        g.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        for (String c : new String[]{"shelfcontents.Tracker", "shelfcontents.Draw", "viewpoint.render.ModelDraws"})
            Class.forName(c, false, ShelfWeaveTest.class.getClassLoader());
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("pzbutter", ShelfWeaveTest.class.getClassLoader()); }
        finally { System.setOut(out); System.setErr(err); }
        String log = buf.toString().replaceAll("(?m)^\\[ZB\\] (patching|Found patch class).*$", "");
        assert !log.contains("ERROR") && !log.contains("Exception") && log.contains("Transformed: shelfcontents.Tracker")
            && log.contains("Transformed: shelfcontents.Draw") && log.contains("Transformed: viewpoint.render.ModelDraws") : log;
        // both target methods exist with no arguments the advice depends on
        Class<?> t = Class.forName("shelfcontents.Tracker", false, ShelfWeaveTest.class.getClassLoader());
        assert java.util.Arrays.stream(t.getDeclaredMethods()).filter(m -> m.getName().equals("check") || m.getName().equals("scan")).count() == 2;
    }
}
