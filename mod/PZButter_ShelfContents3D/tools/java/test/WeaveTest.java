import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import shelf.perf.CheckGate;

/** The gate's rule, then the advice woven by the real ZombieBuddy onto the installed target jar (agent self-attach). */
public class WeaveTest {
    public static void main(String[] args) throws Throwable {
        rule();
        weaves();
        System.out.println("WeaveTest ok");
    }

    static void rule() {
        assert !CheckGate.skip() : "the first call runs";
        assert CheckGate.skip() : "nothing changed: skipped";
        CheckGate.mark();
        assert !CheckGate.skip() && CheckGate.skip() : "a change runs it once";
        long was = CheckGate.ran;
        long start = System.nanoTime();
        while (System.nanoTime() - start < 2_050_000_000L) Thread.onSpinWait();
        assert !CheckGate.skip() && CheckGate.ran == was + 1 : "the backstop runs it after 2 s";
    }

    static void weaves() throws Throwable {
        java.lang.reflect.Field g = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
        g.setAccessible(true);
        g.set(null, net.bytebuddy.agent.ByteBuddyAgent.install());
        Class.forName("shelfcontents.Tracker", false, WeaveTest.class.getClassLoader());
        PrintStream out = System.out, err = System.err;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        PrintStream cap = new PrintStream(buf, true);
        System.setOut(cap);
        System.setErr(cap);
        try { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches("shelf.perf", WeaveTest.class.getClassLoader()); }
        finally { System.setOut(out); System.setErr(err); }
        String log = buf.toString();
        assert !log.contains("ERROR") && !log.contains("Exception") && log.contains("Transformed: shelfcontents.Tracker") : log;
        // both target methods exist with no arguments the advice depends on
        Class<?> t = Class.forName("shelfcontents.Tracker", false, WeaveTest.class.getClassLoader());
        assert java.util.Arrays.stream(t.getDeclaredMethods()).filter(m -> m.getName().equals("check") || m.getName().equals("scan")).count() == 2;
    }
}
