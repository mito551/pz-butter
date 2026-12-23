package pzbutter;

import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.UpValue;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;

/**
 * modEventFilters, SkullysZombieCollision: every 200 ms its UpdateCandidates reads the animation state of every zombie with a
 * player target (a dozen string searches each) and only then drops those beyond MaxDistSq. The state reader is swapped for one
 * that answers "none" for a zombie beyond that distance - the same zombies are dropped - and asks the mod's own for the rest.
 */
public final class SkullyNear {
    private SkullyNear() {}

    static final Guard guard = new Guard("modEventFilters");

    @LuaMethod(name = "pzbSkullyNear", global = true)
    public static boolean install() {
        try {
            LuaClosure handler = Callbacks.find("OnPlayerUpdate", "ZombieHitboxCollision.lua");
            if (handler == null || !swap(handler)) {
                Log.say("modEventFilters: Skully's hitbox code is not the one read, left alone");
                return false;
            }
            guard.arm();
            Log.say("modEventFilters: Skully's hitbox scan checks distance first");
            return true;
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    /** Finds UpdateCandidates below the handler and replaces its state reader; false when the shape differs. */
    static boolean swap(LuaClosure handler) {
        for (UpValue a : handler.upvalues) {
            if (!(a.getValue() instanceof LuaClosure separation)) continue;
            for (UpValue b : separation.upvalues) {
                if (!(b.getValue() instanceof LuaClosure scan)) continue;
                UpValue reader = null;
                KahluaTable settings = null;
                for (UpValue c : scan.upvalues) {
                    Object v = c.getValue();
                    if (v instanceof LuaClosure f && f.prototype.numParams == 1
                        && java.util.Arrays.asList(f.prototype.constants).contains("getActionStateName")) reader = c;   // math.min takes one too
                    else if (v instanceof KahluaTable t && (t.rawget("MaxDistSq") != null || t.rawget("BaseRadius") != null)) settings = t;
                }
                if (reader != null && settings != null) {
                    reader.setValue(near((LuaClosure) reader.getValue(), settings));
                    return true;
                }
            }
        }
        return false;
    }

    private static JavaFunction near(LuaClosure stock, KahluaTable settings) {
        Double none = 0.0;   // the mod's STATE_NONE
        return (frame, args) -> {
            Object o = frame.get(0);
            IsoPlayer p = IsoPlayer.getInstance();
            if (guard.on && o instanceof IsoZombie z && p != null && settings.rawget("MaxDistSq") instanceof Double max) {
                double dx = (double) z.getX() - p.getX(), dy = (double) z.getY() - p.getY();
                if (dx * dx + dy * dy > max) { frame.push(none); return 1; }
            }
            frame.push(LuaManager.thread.call(stock, o, null, null));
            return 1;
        };
    }
}
