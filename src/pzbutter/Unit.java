package pzbutter;

import java.util.HashMap;
import java.util.Map;

/**
 * The 24 feature units (Plan 39). A unit's settings key is a visible FLAG, default true. A part key of the unit
 * answers like its unit (Settings.flag); the unit's parts keep their own failure Guards.
 */
public enum Unit {
    PRESENT("present", "Present & pacing"), LIGHTING("lighting", "Lighting"), BAKES("bakes", "Chunk textures & bakes"),
    CUTAWAY("cutaway", "Cutaway, roofs & trees"), WEATHER("weather", "Weather effects"), GPU("gpu", "GPU submission"),
    CHARACTERS("characters", "Characters on screen"), VISIBILITY("visibility", "Visibility & occlusion"),
    ENTITY("entity", "Entity update"), LOOKUPS("lookups", "Fast lookups"), STREAMING("streaming", "World streaming"),
    SOUND("sound", "Sound"), LUABUDGET("luabudget", "luaBudget", "LuaBudget"), LUA_ENGINE("luaengine", "luaEngine", "Lua engine"),
    LOGS("logs", "Logs & file writes"), UI("ui", "UI, map included"), LAUNCH("launch", "Launch flags"),
    LOAD_CACHE("loadcache", "loadCache", "Load from cache"), LOAD_PARALLEL("loadparallel", "loadParallel", "Load in parallel"),
    PARSERS("parsers", "Faster parsers & decoders"), BOOT_SCREENS("bootscreens", "bootScreens", "Boot screens"),
    POWER("power", "CPU & GPU power"), MEMORY("memory", "Memory & GC"), SERVER("server", "Server & network");

    private final String seed, key, title;

    Unit(String seed, String title) { this(seed, seed, title); }
    Unit(String seed, String key, String title) { this.seed = seed; this.key = key; this.title = title; }

    /** The unit's settings key (lower camel name; LUABUDGET keeps the existing luaBudget). */
    public String key() { return key; }
    String title() { return title; }

    private static final Map<String, Unit> BY_SEED = new HashMap<>(), BY_KEY = new HashMap<>();
    static { for (Unit u : values()) { BY_SEED.put(u.seed, u); BY_KEY.put(u.key, u); } }

    /** The unit named by a seed-table id (Keys META unit=...), or null. */
    static Unit fromSeed(String id) { return BY_SEED.get(id); }

    /** The unit whose switch is this key, or null. */
    static Unit ofUnitKey(String key) { return BY_KEY.get(key); }

    /** The unit of a part, option, param or fix key, or null. */
    public static Unit of(String key) {
        Keys.Key k = Keys.BY_NAME.get(key);
        return k == null ? null : k.unit();
    }
}
