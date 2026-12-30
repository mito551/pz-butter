package kit;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/**
 * Plan 38 T19/T20 add-on kit (copied into each add-on's package at build time by tools/addon.sh): one item's off switch (five
 * failures turn it off for the session) and the lookups every item shares. The add-on's GateConfig gives its log tag, its held
 * prefix and the end of its off line. Targets are reached by class name: their jars are not on the compile path.
 */
public final class Gate {
    private final String name;
    public volatile boolean on = true;
    private int fails;

    public Gate(String name) { this.name = name; }

    /**
     * A held item: off unless the JVM property pzbutter.&lt;prefix&gt;.&lt;name&gt;=true, or (Plan 38 T20) the overrides line of
     * Zomboid/PZButter.properties holds +&lt;prefix&gt;.&lt;name&gt;. Read without PZ Butter's own classes: the add-on runs without it.
     */
    public static Gate held(String name) {
        Gate g = new Gate(name);
        if (!heldOn(GateConfig.PREFIX, name)) g.on = false;
        return g;
    }

    public static boolean heldOn(String prefix, String name) {
        return Boolean.getBoolean("pzbutter." + prefix + "." + name) || Overrides.on(prefix + "." + name);
    }

    public void fail(Throwable t) {
        if (!on) return;
        if (++fails >= 5) {
            on = false;
            say(String.valueOf(t), GateConfig.FAIL_SUFFIX);
        }
    }

    public void off(String why) {
        if (!on) return;
        on = false;
        say(why, true);
    }

    private void say(String why, boolean suffix) {
        System.out.println("[" + GateConfig.TAG + "] " + name + " off: " + why + (suffix ? GateConfig.suffix(why) : ""));
    }

    /** A target class by name, from whichever loader can see it. */
    public static Class<?> cls(String name) throws ClassNotFoundException {
        ClassLoader[] ls = {Gate.class.getClassLoader(), Thread.currentThread().getContextClassLoader(), ClassLoader.getSystemClassLoader()};
        ClassNotFoundException last = null;
        for (ClassLoader l : ls) {
            if (l == null) continue;
            try { return Class.forName(name, false, l); } catch (ClassNotFoundException e) { last = e; }
        }
        throw last != null ? last : new ClassNotFoundException(name);
    }

    public static VarHandle field(Class<?> owner, String field, Class<?> type) throws ReflectiveOperationException {
        return MethodHandles.privateLookupIn(owner, MethodHandles.lookup()).findVarHandle(owner, field, type);
    }

    public static VarHandle staticField(Class<?> owner, String field, Class<?> type) throws ReflectiveOperationException {
        return MethodHandles.privateLookupIn(owner, MethodHandles.lookup()).findStaticVarHandle(owner, field, type);
    }

    /** The overrides line, read once per JVM; whitespace-separated tokens, +id on (the same rule as PZ Butter's Overrides.parse). */
    public static final class Overrides {
        private static volatile java.util.Set<String> on;

        static boolean on(String id) {
            java.util.Set<String> s = on;
            // pzbutter.folder: PZ Butter names the game's folder there when the game was started with -cachedir=
            if (s == null) on = s = read(new java.io.File(System.getProperty("pzbutter.folder", System.getProperty("user.home") + "/Zomboid"), "PZButter.properties"));
            return s.contains(id);
        }

        public static java.util.Set<String> read(java.io.File f) {
            java.util.Set<String> out = new java.util.HashSet<>();
            try (var in = new java.io.FileInputStream(f)) {
                var p = new java.util.Properties();
                p.load(in);
                String line = p.getProperty("overrides");
                if (line != null) for (String t : line.trim().split("\\s+")) if (t.length() > 1 && t.charAt(0) == '+') out.add(t.substring(1));
            } catch (Exception ignored) { }   // no file (no PZ Butter): nothing held is on
            return out;
        }

        public static void resetForTest() { on = null; }
    }
}
