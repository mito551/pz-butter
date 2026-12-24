package etw.perf;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import me.zed_0xff.zombie_buddy.Patch;
import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.scripting.objects.CharacterTrait;

/**
 * Single per-tick dispatcher for ETW. Runs right after the game's OnTick event and calls the
 * registered Lua handlers only when their Java-side gate says there is work, so idle players cost
 * no Lua calls at all.
 *
 * Gates:
 *   always      fn()            every tick while registered (Lua adds/removes it as work starts/stops)
 *   players     fn(player)      each online player that has any listed trait or active ETW tick state
 *   traitWork   fn(player, due) like players, but only when one of those traits has work this tick (see Due)
 *   local       fn(player)      the local player when it has any listed trait
 *   sleepMoodle fn(player)      the local player when its SleepHealthMoodle backing data is incomplete
 */
public final class Tick {
    private Tick() {}

    private static final int ALWAYS = 0, PLAYERS = 1, LOCAL = 2, SLEEP_MOODLE = 3, TRAIT_WORK = 4;
    private static final Object[] NO_ARGS = new Object[0];

    private static final class Handler {
        final Object fn;
        final int gate;
        final CharacterTrait[] traits;
        Handler(Object fn, int gate, CharacterTrait[] traits) { this.fn = fn; this.gate = gate; this.traits = traits; }
    }

    private static final LinkedHashMap<String, Handler> byId = new LinkedHashMap<>();
    // Snapshot rebuilt on every change, so handlers may register/unregister while the tick runs.
    private static Handler[] handlers = new Handler[0];
    // Lua state the handlers belong to; a reload (new save, MP connect) makes them stale.
    private static Object env;
    private static boolean warned;

    // ETW-3: the minute lane. EveryOneMinute handlers registered here do not run in the minute's
    // own frame: each following tick runs one of them, and a new minute restarts the lane.
    private static final ArrayList<Object> minuteFns = new ArrayList<>();
    private static int minuteCursor;
    private static boolean minuteDue;
    // public: MinutePatch.exit is inlined into zombie.GameTime, which may not read a private field
    public static long lastMinuteStamp;

    private static void clearLane() {
        minuteFns.clear();
        minuteCursor = 0;
        minuteDue = false;
    }

    @LuaMethod(name = "etwPerfTickRegister", global = true)
    public static void register(String id, Object fn, String gate, Object traits) {
        if (env != LuaManager.env) { byId.clear(); clearLane(); env = LuaManager.env; }
        byId.remove(id);
        byId.put(id, new Handler(fn, parseGate(gate), toTraits(traits)));
        handlers = byId.values().toArray(new Handler[0]);
    }

    @LuaMethod(name = "etwPerfTickUnregister", global = true)
    public static void unregister(String id) {
        if (byId.remove(id) != null) handlers = byId.values().toArray(new Handler[0]);
    }

    /** ETW-3: register an Events.EveryOneMinute handler on the lane (once per function). */
    @LuaMethod(name = "etwPerfMinuteRegister", global = true)
    public static void registerMinute(Object fn) {
        if (env != LuaManager.env) { byId.clear(); handlers = new Handler[0]; clearLane(); env = LuaManager.env; }
        if (fn != null && !minuteFns.contains(fn)) minuteFns.add(fn);
    }

    /** ETW-3: take a handler off the lane; a mid-drain removal must skip nobody. */
    @LuaMethod(name = "etwPerfMinuteUnregister", global = true)
    public static void unregisterMinute(Object fn) {
        int i = minuteFns.indexOf(fn);
        if (i < 0) return;
        minuteFns.remove(i);
        if (i < minuteCursor) minuteCursor--;
    }

    /** ETW-3: a game-minute boundary was observed; the lane restarts, one handler per following tick. */
    public static void minuteRolled() {
        minuteDue = true;
        minuteCursor = 0;
    }

    /** ETW-3: the handler to call this tick, or null; advancing the lane is this method's own job. */
    public static Object nextMinuteFn() {
        if (!minuteDue) return null;
        if (minuteFns.isEmpty()) { minuteDue = false; minuteCursor = 0; return null; }
        if (minuteCursor >= minuteFns.size()) minuteCursor = 0;
        Object fn = minuteFns.get(minuteCursor++);
        if (minuteCursor >= minuteFns.size()) { minuteDue = false; minuteCursor = 0; }
        return fn;
    }

    /**
     * ETW-3: the game fires EveryOneMinute inside GameTime.update exactly when minutesStamp moved
     * (previousMinuteStamp != minutesStamp, bytecode 42.22). Watching the stamp at update's exit
     * marks the lane due on the same condition, without touching the event list.
     */
    @Patch(className = "zombie.GameTime", methodName = "update")
    public static class MinutePatch {
        @Patch.OnExit
        public static void exit() {
            zombie.GameTime gt = zombie.GameTime.getInstance();
            long stamp = gt == null ? lastMinuteStamp : gt.getMinutesStamp();
            boolean rolled = stamp != lastMinuteStamp;
            lastMinuteStamp = stamp;
            if (rolled) minuteRolled();
        }
    }

    @Patch(className = "zombie.gameStates.IngameState", methodName = "onTick")
    public static class OnTickPatch {
        @Patch.OnExit
        public static void exit() { Tick.run(); }
    }

    public static void run() {
        if (env != LuaManager.env) { byId.clear(); handlers = new Handler[0]; clearLane(); return; }
        Object fn = nextMinuteFn();
        if (fn != null) {
            try {
                call(fn, null);
            } catch (Throwable t) {
                if (!warned) { warned = true; System.out.println("[ETW_Perf] tick handler failed: " + t); }
            }
        }
        Handler[] hs = handlers;
        if (hs.length == 0) return;
        List<IsoPlayer> online = null;
        IsoPlayer local = null;
        boolean localResolved = false;
        for (Handler h : hs) {
            try {
                switch (h.gate) {
                    case ALWAYS -> call(h.fn, null);
                    case PLAYERS -> {
                        if (online == null) online = players();
                        for (int i = 0; i < online.size(); i++) {
                            IsoPlayer p = online.get(i);
                            if (p != null && (hasAny(p, h.traits) || etwStateActive(p.getModData()))) call(h.fn, p);
                        }
                    }
                    case TRAIT_WORK -> {
                        if (online == null) online = players();
                        for (int i = 0; i < online.size(); i++) {
                            IsoPlayer p = online.get(i);
                            if (p == null) continue;
                            KahluaTable data = p.getModData();
                            boolean active = etwStateActive(data);
                            if (!active && !hasAny(p, h.traits)) continue;
                            int due = active && !Due.onlyProtected(table(data, "EvolvingTraitsWorld")) ? Due.ALL : Due.of(p, data);
                            if (due != 0) Due.call(h.fn, p, due);
                            if (due == Due.ALL) Due.ran(p, data);
                        }
                    }
                    case LOCAL, SLEEP_MOODLE -> {
                        if (!localResolved) { local = IsoPlayer.getInstance(); localResolved = true; }
                        if (local == null) break;
                        boolean due = h.gate == LOCAL ? hasAny(local, h.traits) : sleepMoodleIncomplete(local.getModData());
                        if (due) call(h.fn, local);
                    }
                    default -> {}
                }
            } catch (Throwable t) {
                if (!warned) { warned = true; System.out.println("[ETW_Perf] tick handler failed: " + t); }
            }
        }
    }

    private static void call(Object fn, Object arg) {
        if (arg == null) LuaManager.caller.protectedCallVoid(LuaManager.thread, fn, NO_ARGS);
        else LuaManager.caller.protectedCallVoid(LuaManager.thread, fn, arg);
    }

    /**
     * getOnlinePlayers() returns ArrayList on 42.22 and List on 42.23. The JVM links a call by its full
     * descriptor, so a direct call built against one game version throws NoSuchMethodError on the other;
     * the handle is looked up by name and adapted to List.
     */
    private static final MethodHandle ONLINE = onlineHandle();

    private static MethodHandle onlineHandle() {
        try {
            return MethodHandles.publicLookup().unreflect(LuaManager.GlobalObject.class.getMethod("getOnlinePlayers"))
                .asType(MethodType.methodType(List.class));
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.out.println("[ETW_Perf] getOnlinePlayers not found, single-player list only: " + e);
            return null;
        }
    }

    /** Same list as ETW_CommonFunctions.playersList(): online players, or the local player in SP. */
    @SuppressWarnings("unchecked")
    private static List<IsoPlayer> players() {
        try {
            List<IsoPlayer> list = ONLINE == null ? null : (List<IsoPlayer>) (List<?>) ONLINE.invokeExact();
            if (list != null && !list.isEmpty()) return list;
        } catch (Throwable t) { /* fall through to the local player */ }
        IsoPlayer p = IsoPlayer.getInstance();
        ArrayList<IsoPlayer> one = new ArrayList<>(1);
        if (p != null) one.add(p);
        return one;
    }

    private static boolean hasAny(IsoPlayer p, CharacterTrait[] traits) {
        for (CharacterTrait t : traits) if (p.hasTrait(t)) return true;
        return false;
    }

    // ponytail: reads the player's current ETW table, not the MP-server reference that
    // getETWModData() restores after a client sync replaced it; any trait-gated call or the
    // minute update repairs it, upgrade by passing the reference table from Lua if that matters.
    /** Mirrors the trait-independent work in everyTickUpdate: starting-injury snapshots and Indefatigable protection. */
    static boolean etwStateActive(KahluaTable modData) {
        KahluaTable etw = table(modData, "EvolvingTraitsWorld");
        if (etw == null) return false;
        if (etw.rawget("IndefatigableProtectionExpiresAt") instanceof Double d && d > 0) return true;
        return injured(etw);
    }

    /** A starting injury is recorded. */
    static boolean injured(KahluaTable etw) {
        KahluaTable snaps = table(etw, "InjurySnapshotSystem");
        return snaps != null && (nonEmpty(snaps, "InjuredBodyParts") || nonEmpty(snaps, "BurnedBodyParts") || nonEmpty(snaps, "BrokenBodyParts"));
    }

    /** Mirrors ETW_Moodles.ensureMoodleModData(): true when any backing field is missing. */
    static boolean sleepMoodleIncomplete(KahluaTable modData) {
        KahluaTable m = table(table(modData, "Moodles"), "SleepHealthMoodle");
        return m == null || m.rawget("Level") == null || m.rawget("GoodBadNeutral") == null || m.rawget("Value") == null;
    }

    static KahluaTable table(KahluaTable t, String key) {
        return t != null && t.rawget(key) instanceof KahluaTable v ? v : null;
    }

    private static boolean nonEmpty(KahluaTable t, String key) {
        KahluaTable v = table(t, key);
        return v != null && !v.isEmpty();
    }

    private static int parseGate(String gate) {
        if (gate == null) return ALWAYS;
        return switch (gate) {
            case "players" -> PLAYERS;
            case "traitWork" -> TRAIT_WORK;
            case "local" -> LOCAL;
            case "sleepMoodle" -> SLEEP_MOODLE;
            default -> ALWAYS;
        };
    }

    private static CharacterTrait[] toTraits(Object traits) {
        ArrayList<CharacterTrait> out = new ArrayList<>();
        if (traits instanceof KahluaTable t) {
            for (int i = 1; i <= t.len(); i++) if (t.rawget(i) instanceof CharacterTrait c) out.add(c);
        }
        return out.toArray(new CharacterTrait[0]);
    }
}
