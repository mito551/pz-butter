package pzbutter;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Measuring only: -Dpzbutter.devToggle=key1,key2+key3 switches each entry (a key, or keys joined by + as one group) off and on inside one scene, so one launch compares several
 * keys without launch-to-launch noise. Per key four segments of -Dpzbutter.devTogglePeriodSec (default 20): on, off, off, on;
 * then the next key, round and round until the scene ends. A switch flips the guards named after the key and makes Settings
 * read the key as off; every switch writes a "toggle" mark, so the frame log can be split. Only features that check a guard or
 * Settings at run time follow; a class rewritten at load does not (it logs once). vp.<switch> works too, for those
 * that ask their gate while running. Never throws into the scene driver.
 */
public final class DevToggle {
    private static DevToggle live;
    private static boolean started;

    private final List<String> keys;
    private final long periodMs;
    private final Path marks;
    static final String GL_STATE = "vp.glStateShadow";
    private final List<AddonGate> gates = new ArrayList<>();       // those switched off now
    private String off;                                          // the key switched off now, or null
    private final Map<Guard, Boolean> was = new IdentityHashMap<>();

    DevToggle(List<String> keys, long periodMs, Path marks) {
        this.keys = keys;
        this.periodMs = Math.max(1000, periodMs);
        this.marks = marks;
    }

    static List<String> parse(String s) {
        List<String> out = new ArrayList<>();
        if (s != null) for (String k : s.split(",")) if (!k.isBlank()) out.add(k.trim());
        return out;
    }

    /** The key that is off in segment s (on, off, off, on per key), or null. */
    static String offAt(List<String> keys, long s) {
        if (keys.isEmpty() || s < 0) return null;
        long pos = s % 4;
        return pos == 1 || pos == 2 ? keys.get((int) ((s / 4) % keys.size())) : null;
    }

    /** Scene driver, every tick of the scene window: ms since scene.start. */
    public static void sceneTick(long sinceStartMs, long nowMs, Path marks) {
        try {
            if (!started) {
                started = true;
                List<String> k = parse(System.getProperty("pzbutter.devToggle", ""));
                if (k.isEmpty()) return;
                live = new DevToggle(k, Integer.getInteger("pzbutter.devTogglePeriodSec", 20) * 1000L, marks);
                for (String entry : k) for (String key : entry.split("\\+")) {
                    if (key.startsWith("vp.")) { AddonGate g = AddonGate.find(Addons.VP, key.substring(3)); if (g == null || !g.on) Log.say("devToggle: " + key + (g == null ? " has no gate, or its class is not loaded yet" : " is not on in this launch")); }
                    else if (!Keys.BY_NAME.containsKey(key)) Log.say("devToggle: " + key + " is not a settings key; ignored");
                    else if (Guard.ALL.stream().noneMatch(g -> g.name.equals(key))) Log.say("devToggle: " + key + " has no guard, or its class is not loaded yet; its Settings reads follow");
                }
                Log.say("devToggle: " + k + ", " + live.periodMs / 1000 + " s per segment (on, off, off, on)");
            }
            if (live != null) live.tick(sinceStartMs, nowMs);
        } catch (Throwable t) {
            Log.say("devToggle off: " + t);
            live = null;
        }
    }

    /** Scene driver, at scene end: everything back on before the end reports. */
    public static void sceneEnd() {
        try { if (live != null) live.restore(); } catch (Throwable t) { Log.say("devToggle restore: " + t); }
        live = null;
    }

    void tick(long sinceStartMs) { tick(sinceStartMs, System.currentTimeMillis()); }

    private void tick(long sinceStartMs, long nowMs) {
        String want = offAt(keys, sinceStartMs / periodMs);
        if (java.util.Objects.equals(want, off)) return;
        if (off != null) switchOn(nowMs);
        if (want != null) switchOff(want, nowMs);
    }

    void restore() { if (off != null) switchOn(System.currentTimeMillis()); }

    private void switchOff(String entry, long nowMs) {
        off = entry;
        java.util.Set<String> group = java.util.Set.of(entry.split("\\+"));
        for (Guard g : Guard.ALL) if (group.contains(g.name)) { was.put(g, g.on); g.on = false; }
        Settings.liveOff(group);
        if (group.contains(GL_STATE)) VpGlShadow.mute = true;   // it must go on listening
        for (String k : group) if (k.startsWith("vp.") && !k.equals(GL_STATE)) { AddonGate g = AddonGate.find(Addons.VP, k.substring(3)); if (g != null && g.on) { g.on = false; gates.add(g); } }
        mark(entry + ".off", nowMs);
    }

    private void switchOn(long nowMs) {
        String key = off;
        off = null;
        Settings.liveOff(java.util.Set.of());
        for (Map.Entry<Guard, Boolean> e : was.entrySet()) if (e.getValue()) e.getKey().on = true;
        java.util.Set<String> group = java.util.Set.of(key.split("\\+"));
        for (Guard g : Guard.ALL) if (g.auto && group.contains(g.name) && !was.containsKey(g)) g.arm();   // its class loaded while the key was off
        was.clear();
        if (group.contains(GL_STATE)) VpGlShadow.mute = false;
        for (AddonGate g : gates) g.on = true;
        gates.clear();
        mark(key + ".on", nowMs);
    }

    private void mark(String what, long nowMs) {
        if (marks != null) DevMarks.write(marks, DevMarks.line("toggle." + what, nowMs, null));
    }
}
