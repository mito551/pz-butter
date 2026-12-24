package pzbutter;

import java.util.HashSet;
import java.util.List;

import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaTableIterator;
import zombie.characters.AttachedItems.AttachedItems;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoCell;
import zombie.iso.IsoWorld;

/**
 * modFletcher: Fletcher's F.zombieBowsStep asks a few zombies every tick, through Lua, for a bow on their back. This looks
 * at the same zombies; only a tick with one that carries a listed item goes on to the mod's own step.
 */
public final class FletcherBows {
    private FletcherBows() {}

    private static KahluaTable cachedTable;
    private static int cachedSize = -1;
    private static HashSet<String> cachedSet;
    static { WorldExit.join("modFletcher", FletcherBows::clear).holds(() -> cachedTable == null ? 0 : 1); }

    private static void clear() {
        cachedTable = null;
        cachedSet = null;
        cachedSize = -1;
    }

    private static HashSet<String> typesOf(KahluaTable t) {
        int sz = t.size();
        if (t == cachedTable && sz == cachedSize && cachedSet != null) return cachedSet;
        HashSet<String> s = new HashSet<>(Math.max(16, sz * 2));
        for (KahluaTableIterator it = t.iterator(); it.advance(); ) {
            if (it.getValue() != null && it.getKey() instanceof String k) s.add(k);
        }
        cachedTable = t;
        cachedSize = sz;
        cachedSet = s;
        return s;
    }

    /** The mod's own count: math.ceil(zombies * 17 / the milliseconds for one round). */
    static int slice(int zombies, double ms) { return (int) Math.ceil(zombies * 17 / ms); }

    /** Zombies looked at this tick, none of them with an item of the table; -1 where the mod's own step has to run. */
    @LuaMethod(name = "pzbFletcherSlice", global = true)
    public static double sliceWithout(double cursor, double ms, Object backSprites) {
        try {
            IsoCell cell = IsoWorld.instance.currentCell;
            if (cell == null || !(backSprites instanceof KahluaTable types) || !(ms > 0) || !(cursor >= 0)) return -1;
            List<IsoZombie> zombies = cell.getZombieList();
            int n = zombies == null ? 0 : zombies.size();
            if (n == 0) return 0;
            HashSet<String> set = typesOf(types);
            if (set.isEmpty()) return slice(n, ms);
            int per = slice(n, ms);
            long at = (long) cursor;
            for (int i = 0; i < per; i++) {
                AttachedItems items = zombies.get((int) ((at + i) % n)).getAttachedItems();
                if (items == null) continue;
                for (int k = 0, m = items.size(); k < m; k++) {
                    var item = items.get(k).getItem();
                    if (item != null && set.contains(item.getFullType())) return -1;
                }
            }
            return per;
        } catch (Throwable t) { return -1; }
    }

    /** Fast 64-bit fingerprint of a player's equipped/attached items (~30 ns) to gate Fletcher bow sync / HUD checks. */
    @LuaMethod(name = "pzbFletcherBowSig", global = true)
    public static long bowSig(Object playerObj) {
        try {
            if (!(playerObj instanceof IsoPlayer p)) return 0L;
            long h = 0x9E3779B97F4A7C15L;
            h = (h ^ System.identityHashCode(p.getPrimaryHandItem())) * 0xBF58476D1CE4E5B9L;
            h = (h ^ System.identityHashCode(p.getSecondaryHandItem())) * 0xBF58476D1CE4E5B9L;
            AttachedItems att = p.getAttachedItems();
            if (att != null) {
                int n = att.size();
                h ^= n;
                for (int i = 0; i < n; i++) {
                    var item = att.get(i).getItem();
                    h = (h ^ System.identityHashCode(item)) * 0x94D049BB133111EBL;
                }
            }
            return h == 0L ? 1L : h;
        } catch (Throwable t) { return 0L; }
    }
}
