package pzbutter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

import se.krka.kahlua.integration.expose.LuaJavaInvoker;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.LuaCallFrame;

/**
 * Plan 29 Task 2, luaFastGlobals: singleton getters called from Lua ({@code getGameTime()}, {@code GameTime.getInstance()}) skip the
 * reflective LuaJavaInvoker. Every row is a stock method whose whole body is {@code getstatic X.f; areturn} (or one call to such
 * a method), read from the bytecode 2026-11-21 (the ledger holds the list and the rejected shapes). The supplier calls the
 * stock static method itself: the JIT inlines it, and the answer is the stock answer by construction (nothing is stored,
 * so {@code GameTime.setInstance} is followed).
 */
public final class LuaGlobals {
    private LuaGlobals() {}

    public static final Guard guard = new Guard("luaFastGlobals");

    /** The global functions of {@code LuaManager.GlobalObject}: Lua name (= method name) to the read. */
    static final Map<String, Supplier<Object>> GLOBALS = new LinkedHashMap<>();
    /** An exposed class's static {@code getInstance()}: key {@code "GameTime.getInstance"} (table name, method). */
    static final Map<String, Static> CLASS_STATICS = new LinkedHashMap<>();

    record Static(Class<?> cls, Supplier<Object> read) {}

    static {
        GLOBALS.put("getAmbientStreamManager", () -> zombie.Lua.LuaManager.GlobalObject.getAmbientStreamManager());
        GLOBALS.put("getSleepingEvent", () -> zombie.Lua.LuaManager.GlobalObject.getSleepingEvent());
        GLOBALS.put("getPlayer", () -> zombie.Lua.LuaManager.GlobalObject.getPlayer());
        GLOBALS.put("getPerformance", () -> zombie.Lua.LuaManager.GlobalObject.getPerformance());
        GLOBALS.put("getWorldSoundManager", () -> zombie.Lua.LuaManager.GlobalObject.getWorldSoundManager());
        GLOBALS.put("getServerOptions", () -> zombie.Lua.LuaManager.GlobalObject.getServerOptions());
        GLOBALS.put("getScriptManager", () -> zombie.Lua.LuaManager.GlobalObject.getScriptManager());
        GLOBALS.put("getRenderer", () -> zombie.Lua.LuaManager.GlobalObject.getRenderer());
        GLOBALS.put("getGameTime", () -> zombie.Lua.LuaManager.GlobalObject.getGameTime());
        GLOBALS.put("getWorld", () -> zombie.Lua.LuaManager.GlobalObject.getWorld());
        GLOBALS.put("getSandboxOptions", () -> zombie.Lua.LuaManager.GlobalObject.getSandboxOptions());
        GLOBALS.put("getBaseSoundBank", () -> zombie.Lua.LuaManager.GlobalObject.getBaseSoundBank());
        GLOBALS.put("getFMODSoundBank", () -> zombie.Lua.LuaManager.GlobalObject.getFMODSoundBank());
        GLOBALS.put("getCore", () -> zombie.Lua.LuaManager.GlobalObject.getCore());
        GLOBALS.put("getDebugOptions", () -> zombie.Lua.LuaManager.GlobalObject.getDebugOptions());
        GLOBALS.put("getSoundManager", () -> zombie.Lua.LuaManager.GlobalObject.getSoundManager());
        GLOBALS.put("getTextManager", () -> zombie.Lua.LuaManager.GlobalObject.getTextManager());
        GLOBALS.put("getGameClient", () -> zombie.Lua.LuaManager.GlobalObject.getGameClient());
        GLOBALS.put("getServerSettingsManager", () -> zombie.Lua.LuaManager.GlobalObject.getServerSettingsManager());
        GLOBALS.put("getClimateManager", () -> zombie.Lua.LuaManager.GlobalObject.getClimateManager());
        GLOBALS.put("getClimateMoon", () -> zombie.Lua.LuaManager.GlobalObject.getClimateMoon());
        GLOBALS.put("getWorldMarkers", () -> zombie.Lua.LuaManager.GlobalObject.getWorldMarkers());
        GLOBALS.put("getIsoMarkers", () -> zombie.Lua.LuaManager.GlobalObject.getIsoMarkers());
        GLOBALS.put("getErosion", () -> zombie.Lua.LuaManager.GlobalObject.getErosion());
        GLOBALS.put("getHairStylesInstance", () -> zombie.Lua.LuaManager.GlobalObject.getHairStylesInstance());
        GLOBALS.put("getBeardStylesInstance", () -> zombie.Lua.LuaManager.GlobalObject.getBeardStylesInstance());
        GLOBALS.put("getVoiceStylesInstance", () -> zombie.Lua.LuaManager.GlobalObject.getVoiceStylesInstance());
        CLASS_STATICS.put("AmbientStreamManager.getInstance", new Static(zombie.AmbientStreamManager.class, () -> zombie.AmbientStreamManager.getInstance()));
        CLASS_STATICS.put("SandboxOptions.getInstance", new Static(zombie.SandboxOptions.class, () -> zombie.SandboxOptions.getInstance()));
        CLASS_STATICS.put("IsoPlayer.getInstance", new Static(zombie.characters.IsoPlayer.class, () -> zombie.characters.IsoPlayer.getInstance()));
        CLASS_STATICS.put("Core.getInstance", new Static(zombie.core.Core.class, () -> zombie.core.Core.getInstance()));
        CLASS_STATICS.put("ErosionMain.getInstance", new Static(zombie.erosion.ErosionMain.class, () -> zombie.erosion.ErosionMain.getInstance()));
        CLASS_STATICS.put("MainScreenState.getInstance", new Static(zombie.gameStates.MainScreenState.class, () -> zombie.gameStates.MainScreenState.getInstance()));
        CLASS_STATICS.put("BentFences.getInstance", new Static(zombie.iso.BentFences.class, () -> zombie.iso.BentFences.getInstance()));
        CLASS_STATICS.put("BrokenFences.getInstance", new Static(zombie.iso.BrokenFences.class, () -> zombie.iso.BrokenFences.getInstance()));
        CLASS_STATICS.put("FishSchoolManager.getInstance", new Static(zombie.iso.FishSchoolManager.class, () -> zombie.iso.FishSchoolManager.getInstance()));
        CLASS_STATICS.put("IsoCell.getInstance", new Static(zombie.iso.IsoCell.class, () -> zombie.iso.IsoCell.getInstance()));
        CLASS_STATICS.put("ClimateManager.getInstance", new Static(zombie.iso.weather.ClimateManager.class, () -> zombie.iso.weather.ClimateManager.getInstance()));
        CLASS_STATICS.put("ClimateMoon.getInstance", new Static(zombie.iso.weather.ClimateMoon.class, () -> zombie.iso.weather.ClimateMoon.getInstance()));
        CLASS_STATICS.put("ServerOptions.getInstance", new Static(zombie.network.ServerOptions.class, () -> zombie.network.ServerOptions.getInstance()));
        CLASS_STATICS.put("MoodlesUI.getInstance", new Static(zombie.ui.MoodlesUI.class, () -> zombie.ui.MoodlesUI.getInstance()));
        CLASS_STATICS.put("GameTime.getInstance", new Static(zombie.GameTime.class, () -> zombie.GameTime.getInstance()));
    }

    public static void init() { guard.arm(); }

    /** Called from the Lua load entry, after the PZButter table is set: with the key on, replaces the stock invokers. */
    public static void install(KahluaTable env) {
        try { install(env, wanted()); } catch (Throwable t) { guard.fail(t); }
    }

    /** On, and not while UiRetain or UiCensus record the Lua-to-Java calls (they hook the invoker, which a Getter skips). */
    static boolean wanted() { return guard.on && !Settings.flag("uiRetained") && !Settings.flag("uiCensus"); }

    /**
     * Replaces each listed global, and each listed static method of an exposed class table, with a {@link Getter}, only while it is
     * still the stock {@link LuaJavaInvoker}: a function a mod has assigned (and a Getter from an earlier install) stays as it is.
     */
    static void install(KahluaTable env, boolean on) {
        if (!on || env == null) return;
        for (Map.Entry<String, Supplier<Object>> g : GLOBALS.entrySet()) {
            if (env.rawget(g.getKey()) instanceof LuaJavaInvoker stock) env.rawset(g.getKey(), new Getter(stock, g.getValue()));
        }
        for (Map.Entry<String, Static> s : CLASS_STATICS.entrySet()) {
            int dot = s.getKey().indexOf('.');
            if (env.rawget(s.getKey().substring(0, dot)) instanceof KahluaTable t && t.rawget("class") == s.getValue().cls()
                && t.rawget(s.getKey().substring(dot + 1)) instanceof LuaJavaInvoker stock) {
                t.rawset(s.getKey().substring(dot + 1), new Getter(stock, s.getValue().read()));
            }
        }
    }

    /** A zero-argument getter: the stock function for any call with arguments (a bad call or the colon form), else the read. */
    static final class Getter implements JavaFunction {
        private final JavaFunction stock;
        private final Supplier<Object> read;

        Getter(JavaFunction stock, Supplier<Object> read) { this.stock = stock; this.read = read; }

        JavaFunction stock() { return stock; }

        @Override public String toString() { return stock.toString(); }   // tostring(fn) and logs look like the stock function

        @Override public int call(LuaCallFrame frame, int n) {
            if (n > 0) return stock.call(frame, n);
            Object v;
            try { v = read.get(); }
            catch (Throwable t) { return stock.call(frame, 0); }   // stock catches, logs and returns no values
            frame.push(v);
            return 1;
        }
    }
}
