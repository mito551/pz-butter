package vp.perf;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/** One item's off switch (five failures turn it off for the session) and the lookups every item shares. Viewpoint is patched by class name: its jar is not on the compile path. */
public final class Gate {
    private final String name;
    public volatile boolean on = true;
    private int fails;

    public Gate(String name) {
        this.name = name;
        // A/B isolation knob: an explicit pzbutter.vp.<name>=false turns a default-on item off (packCache runs its A/B this way).
        if ("false".equalsIgnoreCase(System.getProperty("pzbutter.vp." + name, ""))) on = false;
    }

    /** A held item: off unless the JVM property pzbutter.vp.<name>=true (until its in-game check passes and the property test is dropped). */
    public static Gate held(String name) {
        Gate g = new Gate(name);
        if (!Boolean.getBoolean("pzbutter.vp." + name)) g.on = false;
        return g;
    }

    public void fail(Throwable t) {
        if (!on) return;
        if (++fails >= 5) {
            on = false;
            System.out.println("[PZ Butter Viewpoint] " + name + " off: " + t);
        }
    }

    public void off(String why) {
        if (!on) return;
        on = false;
        System.out.println("[PZ Butter Viewpoint] " + name + " off: " + why);
    }

    /** A Viewpoint class by name, from whichever loader can see it. */
    public static Class<?> cls(String name) throws ClassNotFoundException {
        ClassLoader[] ls = {Gate.class.getClassLoader(), Thread.currentThread().getContextClassLoader(), ClassLoader.getSystemClassLoader()};
        ClassNotFoundException last = null;
        for (ClassLoader l : ls) {
            if (l == null) continue;
            try { return Class.forName(name, false, l); } catch (ClassNotFoundException e) { last = e; }
        }
        throw last != null ? last : new ClassNotFoundException(name);
    }

    public static VarHandle staticField(Class<?> owner, String field, Class<?> type) throws ReflectiveOperationException {
        return MethodHandles.privateLookupIn(owner, MethodHandles.lookup()).findStaticVarHandle(owner, field, type);
    }

    public static VarHandle field(Class<?> owner, String field, Class<?> type) throws ReflectiveOperationException {
        return MethodHandles.privateLookupIn(owner, MethodHandles.lookup()).findVarHandle(owner, field, type);
    }
}
