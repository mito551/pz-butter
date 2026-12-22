package pzbutter;

import java.util.HashMap;
import java.util.Map;

/**
 * The 24 feature units (Plan 39). A unit's settings key is a visible FLAG, default true. A part key of the unit
 * answers like its unit (Settings.flag); the unit's parts keep their own failure Guards.
 */
public enum Unit {
    PRESENT("present", "Present & pacing", "FRAME TRADEOFF"), LIGHTING("lighting", "Lighting", "RENDER TRADEOFF"), BAKES("bakes", "Chunk textures & bakes", "RENDER TRADEOFF"),
    CUTAWAY("cutaway", "Cutaway, roofs & trees", "RENDER TRADEOFF"), WEATHER("weather", "Weather effects", "RENDER TRADEOFF"), GPU("gpu", "GPU submission", "RENDER TRADEOFF"),
    CHARACTERS("characters", "Characters on screen", "ENTITIES TRADEOFF"), VISIBILITY("visibility", "Visibility & occlusion", "RENDER TRADEOFF"),
    ENTITY("entity", "Entity update", "ENTITIES TRADEOFF"), LOOKUPS("lookups", "Fast lookups", "ENGINE TRADEOFF"), STREAMING("streaming", "World streaming", "WORLD TRADEOFF"),
    SOUND("sound", "Sound", "SOUND TRADEOFF"), LUABUDGET("luabudget", "luaBudget", "LuaBudget", null), LUA_ENGINE("luaengine", "luaEngine", "Lua engine", "LUA TRADEOFF"),
    LOGS("logs", "Logs & file writes", "SYSTEM TRADEOFF"), UI("ui", "UI, map included", "UI TRADEOFF"), LAUNCH("launch", "Launch flags", "BOOT TRADEOFF"),
    LOAD_CACHE("loadcache", "loadCache", "Load from cache", "BOOT TRADEOFF"), LOAD_PARALLEL("loadparallel", "loadParallel", "Load in parallel", "BOOT TRADEOFF"),
    PARSERS("parsers", "Faster parsers & decoders", "BOOT TRADEOFF"), BOOT_SCREENS("bootscreens", "bootScreens", "Boot screens", "BOOT TRADEOFF"),
    POWER("power", "CPU & GPU power", "SYSTEM TRADEOFF"), MEMORY("memory", "Memory & GC", "SYSTEM TRADEOFF"), SERVER("server", "Server & network", "SERVER TRADEOFF");

    private final String seed, key, title, facts;

    Unit(String seed, String title, String facts) { this(seed, seed, title, facts); }
    Unit(String seed, String key, String title, String facts) { this.seed = seed; this.key = key; this.title = title; this.facts = facts; }

    /** The unit's settings key (lower camel name; LUABUDGET keeps the existing luaBudget). */
    public String key() { return key; }
    String title() { return title; }
    /** The unit key's registration facts (Keys.meta); null for LUABUDGET, whose key is registered on its own. */
    String facts() { return facts; }
    /** The id the META unit= tokens and the feature matrix use. */
    String seed() { return seed; }

    private static final Map<String, Unit> BY_SEED = new HashMap<>();
    static { for (Unit u : values()) BY_SEED.put(u.seed, u); }

    /** The unit named by a seed-table id (Keys META unit=...), or null. */
    static Unit fromSeed(String id) { return BY_SEED.get(id); }

    /** The unit of a part, option, param or fix key, or null. */
    public static Unit of(String key) {
        Keys.Key k = Keys.BY_NAME.get(key);
        return k == null ? null : k.unit();
    }
}
