package vpp.perf;

/** One item's off switch (five failures turn it off for the session) and the lookups every item shares. Viewpoint and the target are reached by class name: neither jar is on the compile path. */
public final class Gate {
    private final String name;
    public volatile boolean on = true;
    private int fails;

    /** The A/B isolation knob: an explicit pzbutter.vpp.<name>=false turns any item off (R-227 runs default-on items off this way). */
    public Gate(String name) {
        this.name = name;
        if ("false".equalsIgnoreCase(System.getProperty("pzbutter.vpp." + name, ""))) on = false;
    }

    /** A held item: off unless the JVM property pzbutter.vpp.<name>=true (until its in-game check passes and the property test is dropped). */
    public static Gate held(String name) {
        Gate g = new Gate(name);
        if (!Boolean.getBoolean("pzbutter.vpp." + name)) g.on = false;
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

    /** The target's modversion, as the log line reports it. */
    static volatile String found = "unknown";

    private void say(String why) {
        System.out.println("[PZ Butter VPP] " + name + " off: " + why + " (target 3.3.1 expected, found " + found + ")");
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
}
