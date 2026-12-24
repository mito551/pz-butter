package pzbutter;

import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.List;

/** The horde scan asks which zombies are seen between Viewpoint's own two calls. */
public final class ViewpointCoordTest {
    private ViewpointCoordTest() {}

    /** Stands in for viewpoint.FixHooks. */
    public static final class Hooks {
        static final List<Boolean> calls = new ArrayList<>();
        static boolean boom;
        public static void zombieCull(boolean inside) {
            if (boom) throw new IllegalStateException("boom");
            calls.add(inside);
        }
    }

    static void run() throws Exception {
        ViewpointCoord.use("no.such.Hooks");
        ViewpointCoord.culling(true);
        ViewpointCoord.culling(false);
        assert Hooks.calls.isEmpty() : "without Viewpoint nothing is called";

        ViewpointCoord.use(Hooks.class.getName());
        ViewpointCoord.culling(true);
        ViewpointCoord.culling(false);
        assert Hooks.calls.equals(List.of(true, false)) : "opened, then closed: " + Hooks.calls;

        Hooks.boom = true;
        ViewpointCoord.culling(true);   // must not throw
        Hooks.boom = false;
        ViewpointCoord.culling(false);
        assert Hooks.calls.size() == 2 : "a failing call is not made again";

        ViewpointCoord.use(String.class.getName());
        ViewpointCoord.culling(true);   // a Viewpoint without the call: must not throw
        ViewpointCoord.use("viewpoint.FixHooks");

        assert order().startsWith("culling scan culling") : "Sched.start: the scan runs between the two calls, got " + order();
        System.out.println("[ViewpointCoordTest] ok");
    }

    /** The calls to culling and scan in Sched.start, in code order (the last ones are the finally block's copies). */
    private static String order() throws Exception {
        StringBuilder s = new StringBuilder();
        try (InputStream in = ClassLoader.getSystemResourceAsStream("pzbutter/horde/Sched.class")) {
            for (var m : ClassFile.of().parse(in.readAllBytes()).methods()) {
                if (!m.methodName().equalsString("start") || m.code().isEmpty()) continue;
                for (var e : m.code().get())
                    if (e instanceof InvokeInstruction i && (i.name().equalsString("culling") || i.name().equalsString("scan")))
                        s.append(i.name().stringValue()).append(' ');
            }
        }
        return s.toString();
    }
}
