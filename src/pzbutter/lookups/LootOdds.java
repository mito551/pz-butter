package pzbutter;

import java.util.concurrent.ConcurrentHashMap;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.SandboxOptions;
import zombie.characters.IsoGameCharacter;
import zombie.inventory.ItemContainer;
import zombie.inventory.ItemPickerJava;
import zombie.scripting.ScriptManager;
import zombie.scripting.objects.AmmoType;
import zombie.scripting.objects.Item;
import zombie.scripting.objects.ItemType;

/**
 * lootOddsFast: what a container roll works out again for every item it could hold. The game looks the item up by name four times
 * and finds its loot category with some twenty comparisons and tag lookups. Measured 2026-12-23 (Muldraugh, 350 mods): 1.65 ms per
 * container, a third of it name lookups, a quarter the category. Here the item is looked up once and its category is kept. The
 * odds are the game's own: same numbers, same order of arithmetic, and no random number is drawn here.
 */
@On(Threads.Kind.ANY)
public final class LootOdds {
    private LootOdds() {}

    public static final Guard guard = new Guard("lootOddsFast");

    @Guarded("guard")
    static void init() { guard.arm(); }

    /**
     * An item's category with everything getLootType reads, so a mod that changes an item later gets a new answer.
     * ponytail: tags are compared by number, not one by one; one tag swapped for another in the running game goes unseen.
     */
    record Kept(String type, String name, String category, ItemType itemType, AmmoType ammo, String media, int tags, int capacity, int daysFresh, int flags) {
        static Kept of(Item i, String type) {
            return new Kept(type, i.name, i.displayCategory, i.getItemType(), i.getAmmoType(), i.getRecordedMediaCat(), i.getTags().size(), i.capacity, i.daysFresh, flagsOf(i));
        }

        boolean fits(Item i) {
            return name == i.name && category == i.displayCategory && itemType == i.getItemType() && ammo == i.getAmmoType() && media == i.getRecordedMediaCat()
                && tags == i.getTags().size() && capacity == i.capacity && daysFresh == i.daysFresh && flags == flagsOf(i);
        }

        private static int flagsOf(Item i) {
            return (i.medical ? 1 : 0) | (i.mechanicsItem ? 2 : 0) | (i.survivalGear ? 4 : 0) | (i.ranged ? 8 : 0) | (i.cannedFood ? 16 : 0);
        }
    }

    private static final ConcurrentHashMap<Item, Kept> kept = new ConcurrentHashMap<>();   // Item has no equals: by identity
    private static volatile long keptGen;

    /** The kept category, or null: the game works it out. */
    public static String type(Item i) {
        if (!guard.on || i == null) return null;
        try {
            long g = ScriptPatches.gen;
            if (g != keptGen) { kept.clear(); keptGen = g; }   // scripts were loaded again: the old items are gone
            Kept k = kept.get(i);
            return k != null && k.fits(i) ? k.type : null;
        } catch (Throwable t) { guard.fail(t); return null; }
    }

    public static void keep(Item i, String type) {
        if (!guard.on || i == null || type == null) return;
        try { kept.put(i, Kept.of(i, type)); } catch (Throwable t) { guard.fail(t); }
    }

    /** getActualSpawnChance with one lookup, or NaN: the game works it out (unknown items, and any error). */
    public static float chance(ItemPickerJava.ItemPickerItem item, ItemContainer container, IsoGameCharacter character, float zombieDensity, boolean junk) {
        if (!guard.on) return Float.NaN;
        try {
            String name = item.itemName;
            Item script = ScriptManager.instance.FindItem(name);
            if (script == null) return Float.NaN;
            SandboxOptions box = SandboxOptions.instance;
            float modifier = box.lootItemRemovalListContains(name) || box.lootItemRemovalListContains(ScriptManager.getItemName(name)) ? 0.0F
                : ItemPickerJava.getLootModifierFromType(ItemPickerJava.getLootType(script));
            if (junk && modifier > 0.0F) modifier = 1.0F;
            if (modifier == 0.0F) return 0.0F;
            float base = item.chance * ItemPickerJava.getBaseChanceMultiplier(character, junk, script);
            float density = ItemPickerJava.getAdjustedZombieDensity(zombieDensity, script, junk);
            float overTime = container.getSourceGrid() != null ? box.getCurrentLootMultiplier(container.getSourceGrid()) : box.getCurrentLootMultiplier();
            return (base * 100.0F * modifier + density) * overTime;
        } catch (Throwable t) { guard.fail(t); return Float.NaN; }
    }

    static void resetForTest() { kept.clear(); keptGen = ScriptPatches.gen; }

    @Patch(className = "zombie.inventory.ItemPickerJava", methodName = "getLootType", strictMatch = true)
    @Uses({"lootOddsFast"})
    public static class LootType {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Item item, @Patch.Local("r") String r) {
            r = type(item);
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) Item item, @Patch.Return(readOnly = false) String ret, @Patch.Local("r") String r) {
            if (r != null) ret = r; else keep(item, ret);
        }
    }

    @Patch(className = "zombie.inventory.ItemPickerJava", methodName = "getActualSpawnChance", strictMatch = true)
    @Uses({"lootOddsFast"})
    public static class SpawnChance {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) ItemPickerJava.ItemPickerItem item, @Patch.Argument(1) IsoGameCharacter character,
                                    @Patch.Argument(2) ItemContainer container, @Patch.Argument(3) float zombieDensity, @Patch.Argument(4) boolean junk,
                                    @Patch.Local("r") float r) {
            r = chance(item, container, character, zombieDensity, junk);
            return r == r;   // not NaN
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) float ret, @Patch.Local("r") float r) {
            if (r == r) ret = r;   // NaN: the game answered
        }
    }
}
