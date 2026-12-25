package pzbutter;

import java.util.Map;
import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.core.properties.IsoPropertyType;
import zombie.core.properties.PropertyContainer;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteManager;

/**
 * Repairable Windows speedup: replaces RepairMoveableWindow's Lua sprite scan (which converts the entire 50k+ entry
 * IsoSpriteManager.namedMap via transformIntoKahluaTable and does ~200k Lua->Java calls on first window lookup) with a
 * direct Java scan that writes only the matching broken->unbroken window pairs into brokenWindowMap.
 */
public final class RepairableWindowsFast {
    private RepairableWindowsFast() {}

    /** Populates targetTable (brokenWindowMap) from spriteManager directly in Java. Returns true on success. */
    @LuaMethod(name = "pzbRepairableWindowsMap", global = true)
    public static boolean populate(Object spriteManagerObj, Object targetTableObj) {
        if (!(spriteManagerObj instanceof IsoSpriteManager mgr) || !(targetTableObj instanceof KahluaTable out)) {
            return false;
        }
        try {
            Map<String, IsoSprite> named = mgr.namedMap;
            if (named == null) return false;
            for (var e : named.entrySet()) {
                IsoSprite sp = e.getValue();
                if (sp == null) continue;
                PropertyContainer props = sp.getProperties();
                if (props == null) continue;
                if (!(props.has(IsoFlagType.WindowW) || props.has(IsoFlagType.WindowN))) continue;
                if (!props.has(IsoPropertyType.IS_MOVE_ABLE)) continue;
                String name = e.getKey();
                int id = sp.getID();
                String smashed = props.get(IsoPropertyType.SMASHED_TILE_OFFSET);
                if (smashed != null) {
                    Integer off = parseLuaNum(smashed);
                    if (off != null) {
                        IsoSprite smashedSprite = mgr.getSprite(id + off);
                        if (smashedSprite != null) out.rawset(smashedSprite.getName(), name);
                    }
                }
                String glassRemoved = props.get(IsoPropertyType.GLASS_REMOVED_OFFSET);
                if (glassRemoved != null) {
                    Integer off = parseLuaNum(glassRemoved);
                    if (off != null) {
                        IsoSprite glassRemovedSprite = mgr.getSprite(id + off);
                        if (glassRemovedSprite != null) out.rawset(glassRemovedSprite.getName(), name);
                    }
                }
            }
            return true;
        } catch (Throwable t) {
            Log.say("RepairableWindows fast map fallback: " + t);
            return false;
        }
    }

    /** Matches Lua tonumber() for integer sprite offsets (handles whitespace and optional decimal). */
    private static Integer parseLuaNum(String s) {
        String t = s.trim();
        if (t.isEmpty()) return null;
        try {
            return Integer.parseInt(t);
        } catch (NumberFormatException e) {
            try { return (int) Double.parseDouble(t); }
            catch (NumberFormatException ignored) { return null; }
        }
    }
}
