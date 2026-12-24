package pzbutter;

import java.util.Arrays;

import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import zombie.inventory.InventoryItem;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehiclePart;

/**
 * modDamnlib: damnlib runs the armor script of the vehicle you sit in on every player update, and the script reads the
 * condition, item and saved condition of dozens of parts through Lua to find nothing worn. This keeps what those scripts
 * read (the 79 installed ones, 2026-12-23: part condition, installed item, saveCond, container amount) from the last
 * run, so Mods/DamnLib/PZB_DamnArmor.lua can leave out a run that would read the same values again.
 */
public final class ArmorQuiet {
    private ArmorQuiet() {}

    private static final int FIELDS = 6;
    private static Object owner;
    private static Object[] kept = new Object[0];
    private static int used;
    static { WorldExit.join("modDamnlib", ArmorQuiet::forget).holds(() -> owner == null ? 0 : 1); }

    private static void forget() { owner = null; used = 0; kept = new Object[0]; }

    /** True when this owner's values equal the kept ones; keeps the new values. */
    static boolean same(Object who, Object[] now, int n) {
        boolean same = who == owner && n == used && Arrays.equals(now, 0, n, kept, 0, n);
        if (!same) {
            if (kept.length < n) kept = new Object[n];
            else if (n < used) Arrays.fill(kept, n, used, null);
            System.arraycopy(now, 0, kept, 0, n);
            owner = who;
            used = n;
        }
        return same;
    }

    private static Object[] scratch = new Object[0];

    @LuaMethod(name = "pzbArmorSame", global = true)
    public static boolean armorSame(Object vehicle) {
        try {
            if (!(vehicle instanceof BaseVehicle v)) { forget(); return false; }   // nil: let go of the last vehicle
            int parts = v.getPartCount(), n = 0;
            if (scratch.length < parts * FIELDS) scratch = new Object[parts * FIELDS];
            Object[] s = scratch;
            for (int i = 0; i < parts; i++) {
                VehiclePart p = v.getPartByIndex(i);
                InventoryItem item = p.getInventoryItem();
                KahluaTable data = p.hasModData() ? p.getModData() : null;
                s[n++] = p;
                s[n++] = p.getCondition();   // 0..100: a cached Integer
                s[n++] = item;
                s[n++] = item == null ? null : (Object) item.getCondition();
                s[n++] = data == null ? null : data.rawget("saveCond");
                s[n++] = data == null ? null : data.rawget("contentAmount");
            }
            boolean same = same(v, s, n);
            Arrays.fill(s, 0, n, null);
            return same;
        } catch (Throwable t) {
            owner = null;
            return false;
        }
    }
}
