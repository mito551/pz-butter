package pzbutter;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Whether an item of the Size Matters patch may act (was pzbutter.sm.Gate). All items are off unless the target is enabled
 * (Targets.SIZEMATTER: the mod is on and modSizeMatter is not off) and the active Size Matters is the version they were
 * written against. An item that throws is off for the rest of the session and Size Matters' method runs.
 */
public final class SmGate {
    private SmGate() {}

    static final String BUILT_FOR = "0.4.4";

    private static final Set<String> failed = ConcurrentHashMap.newKeySet();
    static Supplier<String> version = SmGate::activeVersion;
    static Supplier<Boolean> targetOn = () -> Targets.enabled(Targets.Target.SIZEMATTER);
    private static volatile Boolean on;   // null until the first question: the mod list is not known at preload

    static boolean on() {
        Boolean o = on;
        if (o != null) return o;
        if (!targetOn.get()) return false;   // not known yet or off: ask again next time
        String v;
        try { v = version.get(); }
        catch (Throwable t) { v = null; }
        if (v == null) return false;
        boolean ok = BUILT_FOR.equals(v);
        if (!ok) Log.say("sizeMatter: off (Size Matters is " + v + ", built for " + BUILT_FOR + ")");
        return on = ok;
    }

    static boolean item(String id) { return on() && !failed.contains(id); }

    public static void fail(String id, Throwable t) {
        if (failed.add(id)) Log.say("sizeMatter: " + id + " off: " + t);
    }

    static String activeVersionForTest() { return activeVersion(); }

    private static String activeVersion() {
        var mod = zombie.gameStates.ChooseGameInfo.getModDetails("SizeMatter");
        return mod == null ? null : mod.getModVersion();
    }

    static void reset() {
        failed.clear();
        on = null;
    }
}
