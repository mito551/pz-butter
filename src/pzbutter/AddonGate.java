package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Plan 39 T13: the Java add-ons merged into PZ Butter (Viewpoint, Atmospherics, Physics Props, Vehicle Handling, Shelf Contents 3D,
 * Xens GUI) keep their per-item off switch here (was kit.Gate): five failures turn an item off for the session. An add-on's
 * {@link Cfg} gives its log tag, its held prefix and its hidden settings key (mod&lt;Target&gt;, kind MODPATCH). The key and the
 * target mod's presence reach the items through {@link Cfg#refresh}, which Targets.recompute calls after every mod-list change.
 * Targets are reached by class name: their jars are not on the compile path.
 */
public final class AddonGate {
    /** One add-on: log tag, held-item prefix, settings key, and the end of the off line. */
    public static final class Cfg {
        final String tag, prefix, key;
        final boolean failSuffix;
        final Function<String, String> suffix;
        final List<AddonGate> gates = new CopyOnWriteArrayList<>();
        volatile boolean target = true;

        public Cfg(String tag, String prefix, String key, boolean failSuffix, Function<String, String> suffix) {
            this.tag = tag;
            this.prefix = prefix;
            this.key = key;
            this.failSuffix = failSuffix;
            this.suffix = suffix;
        }

        /** The add-on is on or off as a whole: its items follow, except those a failure or their own check turned off. */
        public void refresh(boolean enabled) {
            target = enabled;
            for (AddonGate g : gates) {
                if (!enabled) {
                    if (g.on) { g.on = false; g.offByTarget = true; }
                } else if (g.offByTarget) {
                    g.on = true;
                    g.offByTarget = false;
                }
            }
        }

        /** Test seam: every item back to its constructed state. */
        public void resetForTest() {
            target = true;
            for (AddonGate g : gates) { g.on = g.heldOk; g.offByTarget = false; g.fails.set(0); }
        }
    }

    private final Cfg cfg;
    private final String name;
    public volatile boolean on = true;
    volatile boolean offByTarget;
    private final boolean heldOk;
    private final AtomicInteger fails = new AtomicInteger();

    /** A default-on item. The A/B isolation knob: an explicit pzbutter.&lt;prefix&gt;.&lt;name&gt;=false turns it off for a run (R-227 measures each win alone). */
    public AddonGate(Cfg cfg, String name) { this(cfg, name, !"false".equalsIgnoreCase(System.getProperty("pzbutter." + cfg.prefix + "." + name, ""))); }

    private AddonGate(Cfg cfg, String name, boolean heldOk) {
        this.cfg = cfg;
        this.name = name;
        this.heldOk = heldOk;
        this.on = heldOk && cfg.target;
        this.offByTarget = heldOk && !cfg.target;
        cfg.gates.add(this);
    }

    /** A held item: off unless the JVM property pzbutter.&lt;prefix&gt;.&lt;name&gt;=true, or the overrides line holds +&lt;prefix&gt;.&lt;name&gt;. */
    public static AddonGate held(Cfg cfg, String name) {
        return new AddonGate(cfg, name, heldOn(cfg.prefix, name));
    }

    /** An item that is on unless the JVM property pzbutter.&lt;prefix&gt;.&lt;name&gt;=false, or the overrides line holds -&lt;prefix&gt;.&lt;name&gt;. */
    public static AddonGate shipped(Cfg cfg, String name) {
        return new AddonGate(cfg, name, shippedOn(cfg.prefix, name));
    }

    /** The add-on's item of this name, or null while nothing has asked for it yet. */
    static AddonGate find(Cfg cfg, String name) {
        for (AddonGate g : cfg.gates) if (g.name.equals(name)) return g;
        return null;
    }

    public static boolean shippedOn(String prefix, String name) {
        if ("false".equalsIgnoreCase(System.getProperty("pzbutter." + prefix + "." + name))) return false;
        try { return !"false".equals(Settings.overrideValue(prefix + "." + name)); }
        catch (Throwable t) { return true; }
    }

    public static boolean heldOn(String prefix, String name) {
        return Boolean.getBoolean("pzbutter." + prefix + "." + name) || overrideOn(prefix + "." + name);
    }

    /** Test seam: the overrides tokens, "+id" on. */
    static volatile java.util.function.Predicate<String> overrides = AddonGate::settingsOverride;

    static boolean overrideOn(String id) { return overrides.test(id); }

    private static boolean settingsOverride(String id) {
        try { return "true".equals(Settings.overrideValue(id)); }
        catch (Throwable t) { return false; }
    }

    public void fail(Throwable t) {
        if (!on) return;
        if (fails.incrementAndGet() >= Guard.TRIP_FAILS) {
            synchronized (this) {
                if (!on) return;
                on = false;
                say(String.valueOf(t), cfg.failSuffix);
            }
        }
    }

    public void off(String why) {
        if (!on) return;
        on = false;
        say(why, true);
    }

    private void say(String why, boolean suffix) {
        try { Log.say(cfg.tag + ": " + name + " off: " + why + (suffix ? cfg.suffix.apply(why) : "")); }
        catch (Throwable ignored) { }   // fail and off are called from advice handlers: they never throw
    }

    /** A target class by name, from whichever loader can see it. */
    public static Class<?> cls(String name) throws ClassNotFoundException {
        ClassLoader[] ls = {AddonGate.class.getClassLoader(), Thread.currentThread().getContextClassLoader(), ClassLoader.getSystemClassLoader()};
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
}
