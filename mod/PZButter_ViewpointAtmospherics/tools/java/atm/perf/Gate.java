package atm.perf;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/** One item's off switch (five failures turn it off for the session) and the lookups every item shares. Viewpoint and Atmospherics are patched by class name: their jars are not on the compile path. */
public final class Gate {
    private final String name;
    public volatile boolean on = true;
    private int fails;

    public Gate(String name) { this.name = name; }

    /** A held item: off unless the JVM property pzbutter.atm.<name>=true (until its in-game check passes and the property test is dropped). */
    public static Gate held(String name) {
        Gate g = new Gate(name);
        if (!Boolean.getBoolean("pzbutter.atm." + name)) g.on = false;
        return g;
    }

    public void fail(Throwable t) {
        if (!on) return;
        if (++fails >= 5) {
            on = false;
            say(String.valueOf(t));
        }
    }

    public void off(String why) {
        if (!on) return;
        on = false;
        say(why);
    }

    private void say(String why) {
        // a mismatch is the runtime proof failing, not a sign of another target version
        System.out.println("[PZ Butter ATM] " + name + " off: " + why + (why.startsWith("mismatch") ? "" : " (target 0.2.19 expected)"));
    }

    /** A target or Viewpoint class by name, from whichever loader can see it. */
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
