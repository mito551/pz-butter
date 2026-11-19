import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.vm.KahluaTable;
import wkt.perf.Keys;
import zombie.Lua.LuaManager;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.InventoryContainer;
import zombie.inventory.types.Key;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * WKT-12: a stub container tree (bag in bag) must give the same three lists
 * as the Lua scans — one getAllRecurse per predicate, the predicates written
 * here from the target's Lua source (WKT_Shared / WKT_Hotwire), not from
 * the implementation under test.
 */
public class CarriedTest {
    static {
        LuaManager.platform = new J2SEPlatform();
    }

    // WKT.isKeyItem
    static boolean isKeyItem(InventoryItem item) {
        return item instanceof Key;
    }

    // WKT.isKeyRing — the pcall guards become try/catch, as in the Lua
    static boolean isKeyRing(InventoryItem item) {
        try {
            if (item.hasTag(zombie.scripting.objects.ItemTag.KEY_RING)) return true;
        } catch (Throwable ignored) {
        }
        try {
            if (item.isItemType(zombie.scripting.objects.ItemType.KEY_RING)) return true;
        } catch (Throwable ignored) {
        }
        String t = item.getType();
        return t != null && t.toLowerCase(Locale.ROOT).contains("keyring");
    }

    // Hotwire.isPager
    static boolean isPager(InventoryItem item) {
        String t = item.getType();
        return t != null && t.toLowerCase(Locale.ROOT).contains("pager");
    }

    static <T extends InventoryItem> T id(T item, int n) {
        item.setID(n);
        return item;
    }

    static List<InventoryItem> scan(ItemContainer root, java.util.function.Predicate<InventoryItem> p) {
        return root.getAllRecurse(p, new ArrayList<>());
    }

    static void checkEqual(String what, List<InventoryItem> want, KahluaTable got) {
        if (got == null) throw new AssertionError(what + ": null bucket");
        if (got.len() != want.size())
            throw new AssertionError(what + ": " + got.len() + " items, expected " + want.size());
        for (int i = 0; i < want.size(); i++) {
            if (got.rawget(i + 1) != want.get(i))
                throw new AssertionError(what + ": item " + i + " differs or order changed");
        }
    }

    public static void main(String[] args) throws Exception {
        // bare-JVM minimum: the InventoryItem constructor asks the texture
        // system, which needs a file-system root to relativise against
        zombie.ZomboidFileSystem.instance.base.setWithCatch(
                new java.io.File(System.getProperty("java.io.tmpdir")));

        ItemContainer root = new ItemContainer();
        // bare items all get id 0; AddItem dedupes on id, so give each one
        Key floorKey = id(new Key("Base", "CarKey", "CarKey", ""), 1);
        InventoryItem pager = id(new InventoryItem("Base", "Pager", "Pager", ""), 2);
        InventoryItem ringByName = id(new InventoryItem("Base", "AntiqueKeyring", "AntiqueKeyring", ""), 3);
        InventoryItem plain = id(new InventoryItem("Base", "Apple", "Apple", ""), 4);
        // a Key whose type name says ring: in BOTH lists, as in two Lua scans
        Key ringKey = id(new Key("Base", "KeyRingKey", "KeyRingKey", ""), 5);

        InventoryContainer bag = id(new InventoryContainer("Base", "Schoolbag", "Bag", ""), 6);
        Key bagKey = id(new Key("Base", "HouseKey", "HouseKey", ""), 7);
        InventoryItem bagPager = id(new InventoryItem("Base", "BeeperPager", "BeeperPager", ""), 8);
        InventoryContainer bagInBag = id(new InventoryContainer("Base", "FannyPack", "Bag", ""), 9);
        InventoryItem deepRing = id(new InventoryItem("Base", "LeatherKeyring", "LeatherKeyring", ""), 10);

        root.addItem(floorKey);
        root.addItem(pager);
        root.addItem(ringByName);
        root.addItem(plain);
        root.addItem(ringKey);
        root.addItem(bag);
        bag.getInventory().addItem(bagKey);
        bag.getInventory().addItem(bagPager);
        bag.getInventory().addItem(bagInBag);
        bagInBag.getInventory().addItem(deepRing);

        KahluaTable snap = Keys.carried(root);
        if (snap == null) throw new AssertionError("carried returned null");

        checkEqual("keys", scan(root, CarriedTest::isKeyItem), (KahluaTable) snap.rawget("keys"));
        checkEqual("rings", scan(root, CarriedTest::isKeyRing), (KahluaTable) snap.rawget("rings"));
        checkEqual("pagers", scan(root, CarriedTest::isPager), (KahluaTable) snap.rawget("pagers"));

        int keys = ((KahluaTable) snap.rawget("keys")).len();
        int rings = ((KahluaTable) snap.rawget("rings")).len();
        int pagers = ((KahluaTable) snap.rawget("pagers")).len();
        if (keys != 3) throw new AssertionError("keys: " + keys);           // floorKey, bagKey, ringKey
        if (rings != 3) throw new AssertionError("rings: " + rings);       // ringByName, ringKey, deepRing
        if (pagers != 2) throw new AssertionError("pagers: " + pagers);   // pager, bagPager

        // empty container: three empty lists, not null
        KahluaTable empty = Keys.carried(new ItemContainer());
        if (empty == null) throw new AssertionError("empty container -> null");
        if (((KahluaTable) empty.rawget("keys")).len() != 0
                || ((KahluaTable) empty.rawget("rings")).len() != 0
                || ((KahluaTable) empty.rawget("pagers")).len() != 0)
            throw new AssertionError("empty container: non-empty bucket");

        // not a container: null, so Lua keeps its original path
        if (Keys.carried("nonsense") != null) throw new AssertionError("non-container must be null");

        System.out.println("CarriedTest OK");
    }
}
