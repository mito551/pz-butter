package pzbutter.vaf;

import java.util.ArrayList;
import java.util.HashMap;
import se.krka.kahlua.vm.LuaClosure;
import zombie.Lua.Event;
import zombie.Lua.LuaEventManager;

/**
 * The stock mod works out where the player looks on every frame, in Lua, and hands it to setLook: a third of the mod's cost. Its only
 * reader is computeDrag, which returns at once unless the stock shader edit is in (shaderHasDrag), and this port keeps that edit out
 * (Patches.Shader). So the handler is taken off the event. Found by what it is, not by its line: a function that does nothing but call
 * one other function, and that one names "setLook".
 */
final class Look {
    private Look() {}

    static final String EVENT = "OnRenderTick", NAME = "setLook";
    private static final int EVERY = 300;   // frames: a new world loads the mod's Lua again
    private static int left;

    /** Once a frame, game thread. */
    static void frame() {
        if (--left > 0) return;
        left = EVERY;
        try {
            if (Stock.shaderHasDrag()) return;   // somebody reads it after all
            HashMap<String, Event> events = new HashMap<>();
            LuaEventManager.getEvents(new ArrayList<>(), events);
            Event e = events.get(EVENT);
            if (e != null && drop(e.callbacks)) Log.once("look", "the look direction is no longer worked out every frame: nothing reads it on this Viewpoint");
        } catch (Throwable t) {
            left = Integer.MAX_VALUE;
            Log.once("lookfail", "look direction handler left alone: " + t);
        }
    }

    /** Takes the handler off when exactly one fits. */
    static boolean drop(ArrayList<LuaClosure> callbacks) {
        LuaClosure found = null;
        for (int i = 0; i < callbacks.size(); i++) {
            LuaClosure c = callbacks.get(i);
            if (!fits(c)) continue;
            if (found != null) return false;
            found = c;
        }
        return found != null && callbacks.remove(found);
    }

    static boolean fits(LuaClosure c) {
        if (c == null || c.upvalues.length != 1 || (c.prototype.constants != null && c.prototype.constants.length != 0) || c.upvalues[0] == null) return false;
        if (!(c.upvalues[0].getValue() instanceof LuaClosure inner)) return false;
        if (inner.prototype.constants == null) return false;
        for (Object k : inner.prototype.constants) if (NAME.equals(k)) return true;
        return false;
    }
}
