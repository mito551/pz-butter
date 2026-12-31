package pzbutter;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileWriter;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.WeakHashMap;

/**
 * Frame-time pressure plus the skip rules. Everything except the config load is touched from the
 * main thread only; the hooks ignore other threads.
 *
 * Pressure is the main thread's CPU time per frame, so vsync, fps caps and GPU waits don't count.
 * A rule is "over" when that time is above 1000/fps ms, where fps is the rule's own or targetFps.
 */
public final class LuaBudget {
    static final class Rule {
        /** The folder name of the mod a shipped rule belongs to (what a handler path contains), or null for a user rule. */
        String modDir;
        final String needle;       // lower-case, '/' separated part of the Lua file path
        final int every;           // run a handler (or entity) once every N frames while over
        final String[] events;
        volatile double budgetMs;   // retarget() changes it live
        boolean ownFps;             // a rule with its own fps keeps it
        final String modId;        // a shipped rule's mod; null for a user rule
        final long intervalMs;     // > 0: skip until this much game time has passed (no frame pressure needed)
        boolean over, off;
        /** zombieStride: always over; an entity event runs once in {@code every} of the entity's own updates, a hot entity every time. */
        boolean always;
        /** zombieStride on: the always rule also strides OnZombieUpdate; off, only the behaviour-identical collide quiet skip runs. */
        boolean stride;
        long flippedNs;
        long eligible, skipped;
        Rule(String needle, int every, String[] events, double fps, String modId, long intervalMs) {
            this.needle = needle; this.every = every; this.events = events; this.budgetMs = 1000.0 / fps;
            this.modId = modId; this.intervalMs = intervalMs;
        }
        boolean allows(String ev) { return ev != null && Arrays.asList(events).contains(ev); }
    }

    /** `parseShipped`: the rules whose mod is active, and one line per malformed line. */
    record Shipped(List<Rule> rules, List<String> errors) {}

    /** Per handler closure. Holds no reference to the closure, so the weak key can be collected. */
    static final class State {
        final Rule rule;                                  // null = handler isn't covered by any rule
        Rule q;                                           // quietRule when this handler is the Tripping Zombies one and a user rule owns the rest
        long lastFrame, lastMs = Long.MIN_VALUE;
        final WeakHashMap<Object, long[]> entities = new WeakHashMap<>(); // per zombie/player
        final WeakHashMap<Object, Long> entityMs = new WeakHashMap<>();   // interval rules: per zombie/player
        State(Rule rule, long frame) { this.rule = rule; this.lastFrame = frame - (rule == null ? 0 : rule.every); }
    }

    // Per-frame events whose first argument is the entity being updated.
    private static final Set<String> ENTITY_EVENTS = new HashSet<>(Arrays.asList("OnZombieUpdate", "OnPlayerUpdate", "OnCharacterCollide"));
    // Only these may be skipped. One-shot events (OnGameStart, OnSave, OnCreatePlayer...) must always run.
    static final Set<String> ALLOWED = new HashSet<>(Arrays.asList(
        "OnTick", "OnTickEvenPaused", "OnPlayerUpdate", "OnZombieUpdate"));

    /** Zombies the Lua side wants updated every time (zombieStride's rule skips only the others). Main thread only. */
    private static final Set<Object> hot = java.util.Collections.newSetFromMap(new WeakHashMap<>());
    /** The built-in rule zombieStride adds: Tripping Zombies' handler runs once in STRIDE of a zombie's own updates. */
    static final String STRIDE_NEEDLE = "trippingzombies.lua";
    static final int STRIDE = 6;

    /** Collide quiet skip kept alongside a user rule that matches Tripping Zombies (the user rule covers other events). Null when unused. */
    static Rule quietRule;

    /** Per zombie (V-027 B): [0] quiet deadline frame (wrap-safe int), [1] stride counter (MIN_VALUE = not started). Weak keys, main thread only. */
    private static final Map<Object, int[]> cells = new WeakHashMap<>();

    /** Lua: pzbZombieQuiet(zombie, frames) - the collide handler would return for this zombie for the next {@code frames} frames. Never throws. */
    @se.krka.kahlua.integration.annotations.LuaMethod(name = "pzbZombieQuiet", global = true)
    public static void zombieQuiet(Object zombie, double frames) {
        try {
            if (zombie == null) return;
            int fn = (int) frameNo;
            int want = fn + (int) Math.floor(Math.min(Math.max(frames, 0), 1 << 30));   // floor: expire early, never late; NaN -> 0
            int[] c = cells.get(zombie);
            if (c == null) { c = new int[] { fn, Integer.MIN_VALUE }; cells.put(zombie, c); }
            if ((int) (want - c[0]) > 0) c[0] = want;
        } catch (Throwable t) { /* never throws into Lua */ }
    }

    /** Lua: pzbZombieHot(zombie, true) while something pending needs this zombie's handler every update. Never throws. */
    @se.krka.kahlua.integration.annotations.LuaMethod(name = "pzbZombieHot", global = true)
    public static void zombieHot(Object zombie, boolean on) {
        try {
            if (zombie == null) return;
            if (on) hot.add(zombie); else hot.remove(zombie);
        } catch (Throwable t) { /* never throws into Lua */ }
    }

    static final String DEFAULTS =
        "# Lua Budget. Takes effect at game start.\n"
      + "#\n"
      + "# targetFps: the frame rate you want to keep. A rule starts skipping when the main thread's CPU work\n"
      + "# per frame is above 1000/fps ms (40 fps = 25 ms) and stops again at 85% of that, after at least 2 s.\n"
      + "# It is the work the main thread does, so vsync, an fps cap or a slow GPU don't trigger it.\n"
      + "targetFps=40\n"
      + "#\n"
      + "# rule.<n>=<part of the Lua file path>|<run once every N frames>|<events>[|<fps for this rule>]\n"
      + "#   events: comma separated, only OnTick, OnTickEvenPaused, OnPlayerUpdate, OnZombieUpdate.\n"
      + "#   fps: optional, overrides targetFps for this rule (10-240); the word always instead: the rule is always on and\n"
      + "#   runs a zombie or player event once in N of that entity's own updates.\n"
      + "# Per-zombie/per-player events are skipped per entity, so each one still runs every Nth frame.\n"
      + "# Only skip handlers that refresh something. One that adds up a value per call (boredom, traits,\n"
      + "# timers) changes how fast that value moves. No rules means the mod does nothing.\n"
      + "#\n"
      + "# rule.1=wkt_pointer.lua|3|OnTick\n"
      + "# rule.2=ViewpointExtendedSupport.lua|2|OnTick|30\n";

    static volatile boolean enabled;
    /** The old LuaBudget mod's class; two copies would compound their skips. */
    static String oldMod = "luabudget.Budget";
    /** ZombieBuddy may add the old mod's jar after init; Lua events only start once every mod's Java is in. */
    static volatile boolean oldModChecked;
    private static volatile Thread mainThread;
    static List<Rule> rules = new ArrayList<>();
    /** The shipped rules' text: null until read (or set by a test); read once per session. */
    static String shippedText;
    static boolean shippedLoaded;
    static Shipped shippedRules;
    /** The game clock, read once per frame: ms of the game day (of 86,400,000). A test seam. */
    static volatile long gameMs;
    static java.util.function.LongSupplier clock = () -> gameMs;
    /** The Lua file path of a handler closure; null for anything that isn't one. A test seam. */
    static java.util.function.Function<Object, String> pathOf = LuaBudget::reflectedPath;
    private static final WeakHashMap<Object, State> states = new WeakHashMap<>();
    private static final Object[] eventStack = new Object[16];
    private static int depth;
    private static Field nameField;
    private static long frameNo, frames, overFrames, startCpu;
    /** The once-a-minute report window (Plan 38 Minute Window). */
    private static final Window reportWindow = new Window(60_000_000_000L);
    private static double emaMs;
    static final Guard guard = new Guard("luaBudget", () -> enabled = configured = false);
    static { FrameEnd.joinLast(guard, now -> frameEnd()); }
    /** True once init built the rule list; refreshShipped only rebuilds a built list. */
    private static boolean configured;
    private static List<Rule> userRules = List.of();
    private static ThreadMXBean cpuBean;

    private LuaBudget() {}

    static boolean isEnabled() { return enabled; }

    /** True (and luaBudget off, with one log line) when the old LuaBudget mod is on the class path. */
    private static boolean oldModPresent() {
        if (!Main.classPresent(oldMod)) return false;
        enabled = false;
        Log.say("luaBudget off: the LuaBudget mod is also loaded; remove it from the mod list");
        return true;
    }

    public static void init() { init(new File(Dirs.zomboid(), "LuaBudget.properties")); }

    static void init(File f) {
        enabled = configured = false;
        if (!Settings.flag("luaBudget")) return;
        guard.on = true;
        oldModChecked = false;
        if (oldModPresent()) return;
        try {
            if (!f.exists()) try (FileWriter w = new FileWriter(f)) { w.write(DEFAULTS); }
            if (Settings.flag("luaBudgetAuto")) LuaBudgetAuto.prune(f, LuaBudgetAuto.memoryFile(), modDirs().values());
            Properties p = new Properties();
            try (FileInputStream in = new FileInputStream(f)) { p.load(in); }
            double fps = fps(p.getProperty("targetFps", "40"), 40);
            fileFps = fps;
            appliedFps = -1;
            List<Rule> loaded = new ArrayList<>();
            for (String k : new TreeSet<>(p.stringPropertyNames())) {
                if (!k.startsWith("rule.")) continue;
                try { loaded.add(parse(p.getProperty(k), fps)); }
                catch (Exception e) { Log.say("luaBudget: ignoring " + k + ": " + e.getMessage()); }
            }
            try {
                ThreadMXBean b = ManagementFactory.getThreadMXBean();
                if (b.isCurrentThreadCpuTimeSupported()) cpuBean = b;
            } catch (Throwable t) { cpuBean = null; }
            Shipped shipped = shipped();
            rules = new ArrayList<>(loaded);
            quietRule = null;
            for (Rule r : shipped.rules()) if (!userMatches(loaded, r)) rules.add(r);
            {
                Rule st = new Rule(STRIDE_NEEDLE, STRIDE, new String[] { "OnZombieUpdate", "OnCharacterCollide" }, fps, null, 0);   // collide: TZ-4 quiet skip, always on (same behaviour)
                st.always = st.over = true;
                st.stride = Settings.flag("zombieStride");
                boolean own = userMatches(loaded, st);
                if (!own) rules.add(st);
                else { quietRule = new Rule(STRIDE_NEEDLE, STRIDE, new String[] { "OnCharacterCollide" }, fps, null, 0); quietRule.always = quietRule.over = true; }
                Log.say("LuaBudget: Tripping Zombies rule " + (own ? "kept beside your own rule (" : "on (") + STRIDE_NEEDLE + ", collide quiet skip" + (st.stride ? ", stride once in " + STRIDE : "") + ")");
            }
            enabled = !rules.isEmpty();
            hasCpuRules = computeHasCpuRules(rules);
            driveBudget = Settings.flag("luaDriveBudget");
            userRules = loaded;
            configured = true;
            Log.say("luaBudget: target " + fps + " fps, " + loaded.size() + " rule(s), " + shipped.rules().size() + " shipped"
                + (enabled ? "" : ", idle") + (cpuBean == null ? ", no CPU timer, using wall time" : ""));
            for (String e : shipped.errors()) Log.say("luaBudget: " + e);
        } catch (Throwable t) {
            enabled = false;
            Log.say("luaBudget: config failed, disabled: " + t);
        }
    }

    /** The ids of the mods the game loaded, without the load-order backslash prefix. */
    private static Set<String> activeModIds() {
        Set<String> ids = new HashSet<>();
        for (String id : Targets.modIds.get()) if (id != null) ids.add(id.startsWith("\\") ? id.substring(1) : id);
        return ids;
    }

    /** mod id -> the folder name its Lua paths contain; empty when the filesystem cannot say (then rules stay off). */
    private static Map<String, String> modDirs() {
        Map<String, String> out = new HashMap<>();
        try {
            for (String clean : activeModIds()) {
                String dir = zombie.ZomboidFileSystem.instance.getModDir(clean);
                if (dir != null && !dir.isEmpty()) out.put(clean, dir.replace('\\', '/'));
            }
        } catch (Throwable t) { guard.fail(t); }
        return out;
    }

    /** True when the handler path lies under the given mod folder. */
    private static boolean underMod(String path, String modDir) {
        String norm = path.replace('\\', '/');
        String d = modDir.replace('\\', '/').replaceAll("^/+|/+$", "");
        return norm.contains("/" + d + "/") || norm.startsWith(d + "/");
    }

    /** A user rule wins over a shipped rule that would match the same files. */
    private static boolean userMatches(List<Rule> user, Rule shipped) {
        for (Rule u : user) if (u.needle.contains(shipped.needle) || shipped.needle.contains(u.needle)) return true;
        return false;
    }

    /** The shipped rules for the mods that are on; read once per session. */
    static Shipped shipped() {
        if (shippedLoaded) return shippedRules;
        shippedLoaded = true;
        String text = shippedText;
        if (text == null) { text = readShipped(); shippedText = text; }
        Set<String> ids;
        try { ids = activeModIds(); }
        catch (Throwable t) { ids = Set.of(); }   // not readable yet: no shipped rules this session
        shippedRules = parseShipped(text, ids, modDirs());   // init logs the errors
        return shippedRules;
    }

    /** Targets.recompute (each Lua load). init runs inside the mod loader, before the game fills its mod list, so
     *  the shipped rules are matched again against the list the game has now. Never throws. */
    public static void refreshShipped() {
        if (!configured) return;
        Set<String> ids;
        try { ids = activeModIds(); }
        catch (Throwable t) { return; }
        refreshShipped(ids, modDirs());
    }

    static void refreshShipped(Set<String> ids, Map<String, String> dirs) {
        try {
            if (!configured) return;
            String text = shippedText;
            if (text == null) { text = readShipped(); shippedText = text; }
            Shipped s = parseShipped(text, ids, dirs);
            int before = shippedRules == null ? 0 : shippedRules.rules().size();
            List<Rule> next = new ArrayList<>();
            for (Rule r : rules) if (r.modId == null) next.add(r);   // user rules and the Tripping Zombies rule stay
            for (Rule r : s.rules()) if (!userMatches(userRules, r)) next.add(r);
            shippedRules = s;
            shippedLoaded = true;
            rules = next;
            states.clear();   // each handler looks its rule up again
            enabled = !next.isEmpty();
            hasCpuRules = computeHasCpuRules(next);
            if (s.rules().size() != before) {
                Log.say("luaBudget: " + s.rules().size() + " shipped (mod list read at Lua load)");
                for (String e : s.errors()) Log.say("luaBudget: " + e);
            }
        } catch (Throwable t) { guard.fail(t); }
    }

    /** The rules file in the mod folder beside the jar, else the copy inside it; "" when neither is readable. */
    private static String readShipped() {
        try {
            java.nio.file.Path jar = ModCompat.ownJar();
            if (jar != null && java.nio.file.Files.isRegularFile(jar)) {
                java.nio.file.Path f = jar.getParent().getParent().getParent().resolve("pzbutter/lua-rules.txt");
                if (java.nio.file.Files.isRegularFile(f)) return java.nio.file.Files.readString(f);
            }
        } catch (Throwable t) { /* fall through to the jar's copy */ }
        try (java.io.InputStream in = LuaBudget.class.getResourceAsStream("/pzbutter/lua-rules.txt")) {
            return in == null ? "" : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) { return ""; }
    }

    /** The shipped rules for {@code activeMods}; a malformed line is one error naming its line number. */
    static Shipped parseShipped(String text, Set<String> activeMods) {
        return parseShipped(text, activeMods, Map.of());
    }

    /** The shipped rules for {@code activeMods} (id -> folder); a malformed line is one error naming its line number. */
    static Shipped parseShipped(String text, Set<String> activeMods, Map<String, String> dirs) {
        List<Rule> out = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            try {
                String[] p = line.split("\\|", 5);
                if (p.length < 4) throw new IllegalArgumentException("needs mod|path|events|interval");
                String modId = p[0].trim();
                if (modId.isEmpty()) throw new IllegalArgumentException("empty mod id");
                String needle = p[1].trim().replace('\\', '/').toLowerCase(Locale.ROOT);
                if (needle.isEmpty()) throw new IllegalArgumentException("empty path");
                String[] events = Arrays.stream(p[2].split(",")).map(String::trim).toArray(String[]::new);
                for (String e : events) if (!ALLOWED.contains(e)) throw new IllegalArgumentException("event " + e + " can't be skipped");
                String f4 = p[3].trim();
                boolean stride = f4.regionMatches(true, 0, "always:", 0, 7);
                int every = 2;
                long interval = 0;
                if (stride) {
                    every = Integer.parseInt(f4.substring(7).trim());
                    if (every < 2 || every > 60) throw new IllegalArgumentException("every must be 2-60");
                    for (String e : events) if (!ENTITY_EVENTS.contains(e)) throw new IllegalArgumentException("always needs entity events");
                } else {
                    interval = Long.parseLong(f4);
                    if (interval < 0) throw new IllegalArgumentException("interval must be 0 or more");
                }
                if (!activeMods.contains(modId)) continue;
                if (p.length > 4 && p[4].trim().startsWith("modHNB:") && !Settings.flag("modHNB")) continue;   // the switch for the shipped HNB lines
                Rule rule = new Rule(needle, every, events, 40, modId, interval);
                if (stride) rule.always = rule.over = rule.stride = true;
                // A handler path carries the mod's folder, not its id, so a rule without a folder can never match.
                rule.modDir = dirs.get(modId);
                if (rule.modDir == null) { errors.add("rules line " + (i + 1) + ": no folder for mod " + modId); continue; }
                out.add(rule);
            } catch (Exception e) {
                errors.add("rules line " + (i + 1) + ": " + e.getMessage());
            }
        }
        return new Shipped(out, errors);
    }

    private static double fps(String s, double dflt) {
        try {
            double v = Double.parseDouble(s.trim());
            return Double.isNaN(v) ? dflt : Math.max(10, Math.min(240, v));
        } catch (NumberFormatException e) { return dflt; }
    }

    static Rule parse(String line, double defaultFps) {
        String[] parts = line.split("\\|");
        if (parts.length < 3) throw new IllegalArgumentException("needs path|every|events");
        String needle = parts[0].trim().replace('\\', '/').toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) throw new IllegalArgumentException("empty path");
        int every = Integer.parseInt(parts[1].trim());
        if (every < 2 || every > 60) throw new IllegalArgumentException("every must be 2-60");
        String[] events = Arrays.stream(parts[2].split(",")).map(String::trim).toArray(String[]::new);
        for (String e : events) if (!ALLOWED.contains(e)) throw new IllegalArgumentException("event " + e + " can't be skipped");
        boolean always = parts.length > 3 && parts[3].trim().equalsIgnoreCase("always");
        double fps = parts.length > 3 && !always ? fps(parts[3], defaultFps) : defaultFps;
        Rule r = new Rule(needle, every, events, fps, null, 0);
        r.ownFps = parts.length > 3 && !always;
        if (always) {
            for (String e : events) if (!ENTITY_EVENTS.contains(e)) throw new IllegalArgumentException("always needs entity events");
            r.always = r.over = r.stride = true;
        }
        return r;
    }

    /** The game's world clock in ms, monotonic and standing still while paused; once per frame. */
    private static long readGameMs() {
        try {
            zombie.GameTime gt = zombie.GameTime.instance;
            if (gt == null) return gameMs;
            // shortcut: getWorldAgeHours() is float math, so a quiet sub-second rule rounds to seconds late in a long save (under-throttle, the safe direction); upgrade to getMinutesStamp plus a frame-integrated remainder only if a rule needs second precision past a few in-game years
            double hours = gt.getWorldAgeHours();
            return hours > 0 ? (long) (hours * 3_600_000.0) : gameMs;
        } catch (Throwable t) { return gameMs; }
    }

    /** A test seam: the given shipped text and mod list become the rules in force. */
    static void loadShippedForTest(String text, Set<String> mods) {
        loadShippedForTest(text, mods, Map.of());
    }

    static void loadShippedForTest(String text, Set<String> mods, Map<String, String> dirs) {
        resetForTest();
        shippedText = text;
        shippedLoaded = true;
        shippedRules = parseShipped(text, mods, dirs);
        rules = new ArrayList<>(shippedRules.rules());
        hasCpuRules = computeHasCpuRules(rules);
        configured = true;
    }

    static void resetForTest() {
        configured = false; userRules = List.of();
        server = false; enabled = false; hasCpuRules = false; driveBudget = false; fixedTickCatchup = false;
        mainThread = null; rules = new ArrayList<>(); states.clear();
        depth = 0; frameNo = frames = overFrames = startCpu = 0; emaMs = 0; reportWindow.reset();
        gameMs = 0; clock = () -> gameMs; pathOf = LuaBudget::reflectedPath;
        drivePressureProbe = LuaBudget::liveDrivePressure;
        catchupProbe = VpTickProbe::isBehind;
        shippedText = null; shippedLoaded = false; shippedRules = null; quietRule = null;
    }

    /** P6.2 ({@code luaDriveBudget}): tighter CPU threshold while driving fast with arriving chunks, plus FixedTick catch-up skip. */
    static boolean driveBudget;
    private static boolean fixedTickCatchup;
    static final float DRIVE_PRESSURE_KMH = 35.0f;
    static final double DRIVE_BUDGET_FACTOR = 0.75;
    static final long DRIVE_FLIP_ON_NS = 500_000_000L;
    static java.util.function.BooleanSupplier drivePressureProbe = LuaBudget::liveDrivePressure;
    static java.util.function.BooleanSupplier catchupProbe = VpTickProbe::isBehind;

    static double effectiveBudgetMs(double baseBudgetMs, boolean drivePressure) {
        return drivePressure ? baseBudgetMs * DRIVE_BUDGET_FACTOR : baseBudgetMs;
    }

    private static boolean liveDrivePressure() {
        return driveBudget && isDrivingWithQueue();
    }

    /** Shared driving-with-chunks-waiting probe reused by LuaBudget (luaDriveBudget) and LuaHeavyTicks (G2). */
    static boolean isDrivingWithQueue() {
        try {
            if (ChunkPacer.lastQueueDepth <= 0 && zombie.iso.IsoChunk.loadGridSquare.isEmpty()) return false;
            zombie.characters.IsoPlayer[] players = zombie.characters.IsoPlayer.players;
            if (players == null) return false;
            for (int i = 0; i < players.length; i++) {
                zombie.characters.IsoPlayer p = players[i];
                if (p == null) continue;
                zombie.vehicles.BaseVehicle v = p.getVehicle();
                if (v != null && Math.abs(v.getCurrentSpeedKmHour()) > DRIVE_PRESSURE_KMH) return true;
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** C-285: true only when at least one rule actually uses CPU-budget pressure (interval-only and always rules need no Wine CPU-time syscall). */
    private static boolean hasCpuRules;

    private static boolean computeHasCpuRules(List<Rule> rs) {
        for (Rule r : rs) if (!r.always && r.intervalMs == 0) return true;
        return false;
    }

    private static long cpuNow() {
        try { return cpuBean != null ? cpuBean.getCurrentThreadCpuTime() : System.nanoTime(); }
        catch (Throwable t) { return System.nanoTime(); }
    }

    /** A dedicated server has no frame loop, so its game tick counts the quiet deadlines. Only the collide quiet skip applies there. */
    private static boolean server;

    public static void serverTick() {
        if (!enabled) return;
        server = true;
        mainThread = Thread.currentThread();
        frameNo++;
    }

    public static void frameStart() {
        if (!enabled) return;
        try {
            mainThread = Thread.currentThread();
            frameNo++;
            fixedTickCatchup = driveBudget && catchupProbe.getAsBoolean();
            startCpu = hasCpuRules ? cpuNow() : 0L;
            gameMs = readGameMs();   // one clock read per frame, for the interval rules
        } catch (Throwable t) { guard.fail(t); }
    }

    /** The file's targetFps, and the target the rules run at now (luaBudgetFps from the options page, 0 = the file's). */
    private static double fileFps = 40, appliedFps = -1;

    /** Rules without an fps of their own aim at this frame rate from now on. */
    static void retarget(double fps) {
        appliedFps = fps;
        for (Rule r : rules) if (!r.ownFps && !r.always && r.intervalMs == 0) r.budgetMs = 1000.0 / fps;
    }

    public static void frameEnd() {
        if (!enabled || Thread.currentThread() != mainThread || startCpu == 0) return;
        try {
            if (frameNo % 60 == 0) {   // once a second: the options page can change the target without a restart
                int set = Settings.num("luaBudgetFps");
                double want = set > 0 ? fps(Integer.toString(set), fileFps) : fileFps;
                if (want != appliedFps) { boolean changed = appliedFps >= 0; retarget(want); if (changed) Log.say("luaBudget: target " + want + " fps, from the options page"); }
            }
            long now = System.nanoTime();
            double ms = Math.max(0, Math.min(250, (cpuNow() - startCpu) / 1e6)); // one long hitch must not pin us over
            startCpu = 0;
            emaMs = emaMs == 0 ? ms : emaMs * 0.9 + ms * 0.1;
            boolean pressure = driveBudget && drivePressureProbe.getAsBoolean();
            boolean any = false;
            for (Rule r : rules) {
                if (r.always) { any = true; continue; }
                double eff = effectiveBudgetMs(r.budgetMs, pressure);
                boolean want = r.over ? emaMs > eff * 0.85 : emaMs > eff;
                long holdNs = (want && pressure) ? DRIVE_FLIP_ON_NS : 2_000_000_000L;
                if (want != r.over && now - r.flippedNs > holdNs) { r.over = want; r.flippedNs = now; }
                any |= r.over;
            }
            frames++;
            if (any) overFrames++;
            if (reportWindow.due(now) >= 0) report();
        } catch (Throwable t) { guard.fail(t); }
    }

    public static void eventEnter(Object event) {
        if (Thread.currentThread() != mainThread) return;
        if (depth < eventStack.length) eventStack[depth] = event;
        depth++;
    }

    public static void eventExit() {
        if (Thread.currentThread() != mainThread) return;
        if (depth > 0) { depth--; if (depth < eventStack.length) eventStack[depth] = null; }
    }

    // TODO: Variant rounds (V-011, V-027)
    /** True when this Lua call should be skipped. */
    public static boolean shouldSkip(Object fn, Object[] args) {
        if (!enabled) return false;
        if (!oldModChecked) { oldModChecked = true; if (oldModPresent()) return false; }
        if (depth == 0 || Thread.currentThread() != mainThread) return false;
        State s = states.get(fn);
        if (s == null) { s = new State(lookup(fn), frameNo); if (quietRule != null) s.q = lookupQuiet(fn); states.put(fn, s); }
        Rule r = s.rule;
        if (r == null ? s.q == null : r.off) return false;
        String ev;
        try { ev = eventName(); } catch (Throwable t) { guard.fail(t); return false; }
        if ((r == null || !r.allows(ev)) && s.q != null && "OnCharacterCollide".equals(ev)) r = s.q;
        if (r == null || r.off) return false;
        if (!r.allows(ev)) return false;
        if (server && !(r.always && "OnCharacterCollide".equals(ev))) return false;
        try {
            Object entity = ENTITY_EVENTS.contains(ev) && args != null && args.length > 0 ? args[0] : null;
            if (r.intervalMs > 0) return interval(r, s, entity);
            if (!r.over) return false;
            r.eligible++;
            if (fixedTickCatchup && ("OnTick".equals(ev) || "OnZombieUpdate".equals(ev))) {
                int[] zc = r.always && entity != null ? cells.get(entity) : null;
                boolean allowSkip = !r.always || (r.stride && zc != null && zc[1] != Integer.MIN_VALUE && !hot.contains(entity));
                if (allowSkip) { r.skipped++; return true; }
            }
            if (r.always) return "OnCharacterCollide".equals(ev) ? quiet(r, entity) : always(r, s, entity);
            long[] last = null;
            if (entity != null) { last = s.entities.get(entity); if (last == null) { last = new long[] { frameNo - r.every }; s.entities.put(entity, last); } }
            long prev = last != null ? last[0] : s.lastFrame;
            if (frameNo - prev >= r.every) {
                if (last != null) last[0] = frameNo; else s.lastFrame = frameNo;
                return false;
            }
            r.skipped++;
            return true;
        } catch (Throwable t) {
            // A rule that cannot decide turns itself off rather than deciding wrongly; one line names it.
            r.off = true;
            Log.say("luaBudget: rule " + (r.modId != null ? r.modId + " " + r.needle : r.needle) + " off after an error: " + t);
            return false;
        }
    }

    /** A quiet rule: the collider is a zombie whose handler would return at its stamp check, so the Lua call is skipped. */
    private static boolean quiet(Rule r, Object entity) {
        if (entity == null) return false;
        int[] c = cells.get(entity);
        if (c == null || (int) (c[0] - (int) frameNo) <= 0) return false;
        r.skipped++;
        return true;
    }

    /** A stride rule: a hot entity (or a call with none) always runs; any other runs once in r.every of its own updates. */
    private static boolean always(Rule r, State s, Object entity) {
        if (entity == null || !r.stride) return false;
        int[] c = cells.get(entity);
        boolean first = c == null || c[1] == Integer.MIN_VALUE;
        if (c == null) { c = new int[] { (int) frameNo, Integer.MIN_VALUE }; cells.put(entity, c); }
        if (c[1] == Integer.MIN_VALUE) c[1] = Math.floorMod(System.identityHashCode(entity), r.every);   // spread, so a pass does not run all on one update
        int n = c[1];
        c[1] = n == Integer.MAX_VALUE ? 0 : n + 1;
        if (first || hot.contains(entity)) return false;   // a new entity's first update always runs
        if (Math.floorMod(n, r.every) == 0) return false;
        r.skipped++;
        return true;
    }

    /** An interval rule: run at most once per intervalMs of game time, whatever the frame rate. */
    private static boolean interval(Rule r, State s, Object entity) {
        r.eligible++;
        long now = clock.getAsLong();
        Long prev = entity != null ? s.entityMs.get(entity) : (s.lastMs == Long.MIN_VALUE ? null : s.lastMs);
        if (prev == null || now < prev || now - prev >= r.intervalMs) {
            if (entity != null) s.entityMs.put(entity, now); else s.lastMs = now;
            return false;
        }
        r.skipped++;
        return true;
    }

    // The game's classes are newer than the JDK this was built with, so they are read by reflection.
    // Closures are looked up once and cached; the event name only when a rule already matched.
    private static Rule lookup(Object fn) {
        String raw;
        try { raw = pathOf.apply(fn); } catch (Throwable t) { guard.fail(t); return null; }
        if (raw == null) return null;
        String norm = raw.replace('\\', '/');
        String path = norm.toLowerCase(Locale.ROOT);
        for (Rule r : rules) {
            if (r.modDir != null && !underMod(norm, r.modDir)) continue;
            if (path.contains(r.needle)) return r;
        }
        return null;
    }

    /** The rules that may skip a handler of this event. */
    /** True when fn has a rule on event e that could skip it (used by LuaSplit hybrid contiguous-run batching). */
    static boolean hasRule(zombie.Lua.Event e, Object fn) {
        if (!enabled) return false;
        Rule r = lookup(fn);
        if (r != null && r.allows(e.name) && !(r.always && !r.stride && !"OnCharacterCollide".equals(e.name))) return true;
        return quietRule != null && quietRule.allows(e.name) && lookupQuiet(fn) != null;
    }

    static List<Rule> rulesFor(zombie.Lua.Event e) {
        if (!enabled) return List.of();
        Set<Rule> out = new java.util.LinkedHashSet<>();
        for (Object fn : e.callbacks) {
            Rule r = lookup(fn);
            if (r != null && r.allows(e.name)) out.add(r);
            else if (quietRule != null && quietRule.allows(e.name) && lookupQuiet(fn) != null) out.add(quietRule);
        }
        // an always rule without a stride only knows how to skip a collision
        out.removeIf(r -> r.always && !r.stride && !"OnCharacterCollide".equals(e.name));
        return new ArrayList<>(out);
    }

    private static Rule lookupQuiet(Object fn) {
        try { String raw = pathOf.apply(fn); return raw != null && raw.replace('\\', '/').toLowerCase(Locale.ROOT).contains(quietRule.needle) ? quietRule : null; }
        catch (Throwable t) { return null; }
    }

    /** The file path of a Lua handler closure, or null for anything else. */
    static String reflectedPath(Object fn) {
        if (!(fn instanceof se.krka.kahlua.vm.LuaClosure c) || c.prototype == null) return null;
        String full = GameCompat.fullName(c.prototype), file = GameCompat.shortName(c.prototype);   // 42.23: Prototype.origin
        return (full == null ? "" : full) + "|" + (file == null ? "" : file);
    }

    private static String eventName() throws ReflectiveOperationException {
        Object ev = eventStack[Math.min(depth, eventStack.length) - 1];
        if (ev == null) return null;
        if (ev instanceof zombie.Lua.Event e) return e.name;   // the game's own event: no reflection on the hot path
        if (nameField == null) nameField = ev.getClass().getField("name");
        return String.valueOf(nameField.get(ev));
    }

    private static void report() {
        StringBuilder sb = new StringBuilder("luaBudget: last 60s: skipping active in " + overFrames + "/" + frames
            + " frames, main-thread work " + Fmt.f1(emaMs) + " ms.");
        for (Rule r : rules) {
            sb.append(" ").append(r.needle).append(": skipped ").append(r.skipped).append("/").append(r.eligible).append(";");
            r.eligible = r.skipped = 0;
        }
        if (quietRule != null) {
            sb.append(" collide quiet: skipped ").append(quietRule.skipped).append("/").append(quietRule.eligible).append(";");
            quietRule.eligible = quietRule.skipped = 0;
        }
        Log.say(sb.toString());
        frames = overFrames = 0;
    }

}
