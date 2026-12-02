package pzbutter.sm;

import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Whether an item of Plan 17b may act. All items are off unless the active Size Matters is the version they were written against.
 * An item whose output is identical to Size Matters' is on unless PZButter.properties says sm.&lt;id&gt;=false; one whose output
 * differs is off unless it says true. An item that throws is off for the rest of the session and Size Matters' method runs.
 */
public final class Gate {
    private Gate() {}

    static final String BUILT_FOR = "0.4.4";
    /** Items whose output differs from Size Matters'. None is built yet: each is added here with its patch. */
    static final Set<String> DIFFERS = Set.of("X1", "X7", "X9");

    private static final Map<String, Boolean> items = new ConcurrentHashMap<>();
    static Supplier<String> version = Gate::activeVersion;
    static Supplier<Properties> settings = Gate::userSettings;
    private static volatile Boolean on;   // null until the first question: the mod list is not known at preload

    public static boolean on() {
        Boolean o = on;
        if (o != null) return o;
        String v;
        try { v = version.get(); }
        catch (Throwable t) { v = null; }
        if (v == null) return false;   // not known yet: ask again next time
        boolean ok = BUILT_FOR.equals(v);
        if (!ok) System.out.println("[PZButter_SizeMatter] off (Size Matters is " + v + ", built for " + BUILT_FOR + ")");
        return on = ok;
    }

    public static boolean item(String id) {
        if (!on()) return false;
        Boolean b = items.get(id);
        return b != null ? b : items.computeIfAbsent(id, Gate::wanted);
    }

    public static void fail(String id, Throwable t) {
        if (!Boolean.FALSE.equals(items.put(id, false))) System.out.println("[PZButter_SizeMatter] " + id + " off: " + t);
    }

    private static boolean wanted(String id) {
        String v;
        try { v = settings.get().getProperty("sm." + id); }
        catch (Throwable t) { v = null; }
        return v == null ? !DIFFERS.contains(id) : v.trim().equalsIgnoreCase("true");
    }

    private static String activeVersion() {
        var mod = zombie.gameStates.ChooseGameInfo.getModDetails("SizeMatter");
        return mod == null ? null : mod.getModVersion();
    }

    private static Properties userSettings() {
        var p = new Properties();
        try (var in = new java.io.FileInputStream(new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "PZButter.properties"))) {
            p.load(in);
        } catch (java.io.IOException e) { /* no file: the defaults */ }
        return p;
    }

    static void reset() {
        items.clear();
        on = null;
    }
}
