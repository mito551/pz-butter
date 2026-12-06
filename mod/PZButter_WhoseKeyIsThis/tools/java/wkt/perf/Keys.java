package wkt.perf;

import java.util.ArrayList;
import java.util.Locale;

import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.Key;
import zombie.scripting.objects.ItemTag;
import zombie.scripting.objects.ItemType;

// TODO: Variant rounds (V-013)
public final class Keys {
    private Keys() {}

    @LuaMethod(name = "wktKeysIn", global = true)
    public static KahluaTable keysIn(Object container) {
        KahluaTable out = LuaManager.platform.newTable();
        if (!(container instanceof ItemContainer ic)) return out;
        ArrayList<InventoryItem> list = ic.getAllRecurse(item -> item instanceof Key);
        if (list == null) return out;
        int i = 1;
        for (InventoryItem item : list) {
            if (item != null) out.rawset(i++, item);
        }
        return out;
    }

    /**
     * WKT-12: one traversal of the container tree classifying what the player
     * carries into keys, key rings and pagers — the same tests the Lua
     * WKT.isKeyItem, WKT.isKeyRing and Hotwire.isPager apply, evaluated
     * independently (a Key named like a ring lands in both lists, as it would
     * in two separate Lua scans). Returns null when anything fails; the Lua
     * side then runs its original functions instead.
     */
    @LuaMethod(name = "wktCarried", global = true)
    public static KahluaTable carried(Object container) {
        try {
            if (!(container instanceof ItemContainer ic)) return null;
            KahluaTable out = LuaManager.platform.newTable();
            KahluaTable keys = LuaManager.platform.newTable();
            KahluaTable rings = LuaManager.platform.newTable();
            KahluaTable pagers = LuaManager.platform.newTable();
            out.rawset("keys", keys);
            out.rawset("rings", rings);
            out.rawset("pagers", pagers);
            int[] nk = {1}, nr = {1}, np = {1};
            ic.getAllRecurse(item -> {
                if (item != null) {
                    if (item instanceof Key) keys.rawset(nk[0]++, item);
                    if (isKeyRing(item)) rings.rawset(nr[0]++, item);
                    if (isPager(item)) pagers.rawset(np[0]++, item);
                }
                return false; // the result list stays empty: one traversal, three buckets
            }, new ArrayList<InventoryItem>());
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean isKeyRing(InventoryItem item) {
        try {
            if (item.hasTag(ItemTag.KEY_RING)) return true;
        } catch (Throwable ignored) {
        }
        try {
            if (item.isItemType(ItemType.KEY_RING)) return true;
        } catch (Throwable ignored) {
        }
        return typeNameContains(item, "keyring");
    }

    private static boolean isPager(InventoryItem item) {
        return typeNameContains(item, "pager");
    }

    private static boolean typeNameContains(InventoryItem item, String needle) {
        try {
            String type = item.getType();
            return type != null && type.toLowerCase(Locale.ROOT).contains(needle);
        } catch (Throwable t) {
            return false;
        }
    }
}
