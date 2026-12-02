package vp.perf;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/** One item's off switch (five failures turn it off for the session) and the lookups every item shares. Viewpoint is patched by class name: its jar is not on the compile path. */
public final class Gate {
    private final String name;
    public volatile boolean on = true;
    private int fails;

    public Gate(String name) { this.name = name; }

    /** A held item: off unless the JVM property pzbutter.vp.<name>=true (until its in-game check passes and the property test is dropped). */
    public static Gate held(String name) {
        Gate g = new Gate(name);
        if (!Boolean.getBoolean("pzbutter.vp." + name)) g.on = false;
        return g;
    }

    /** A gap unit: held, and always off while the PZViewpointOptimizer mod is installed (its own copy would run next to ours). */
    public static Gate gap(String name) {
        Gate g = held(name);
        if (g.on && !gapOn(true, optimizerPresent())) g.off("PZViewpointOptimizer is installed");
        return g;
    }

    /** A unit runs only when its property is set and the optimizer mod is absent. */
    public static boolean gapOn(boolean property, boolean optimizer) { return property && !optimizer; }

    /** True when the PZViewpointOptimizer mod is on the classpath. */
    public static boolean optimizerPresent() {
        try { cls("pz.viewpoint.optimizer.OptimizerConfig"); return true; }
        catch (ClassNotFoundException e) { return false; }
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
