package pzbutter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.DrainableComboItem;
import zombie.inventory.types.InventoryContainer;
import zombie.scripting.objects.Item;
import zombie.scripting.objects.ItemTag;

/**
 * findItemOnce: the eleven searches through a container and its bags find, count and choose what the game's own methods do, and leave the same
 * containers behind. Two equal inventories are built for each case, one searched by each side, because a filter may change what it searches.
 */
final class ItemContainerFastTest {
    static void run() throws Exception {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = ItemContainerFast.rewrite(FastTest.bytes(ItemContainerFast.CLS + ".class"), l);
        check(out != null, "the installed game has the known shape");
        check(FastTransform.verifyError(out, l) == null, "verifies: " + FastTransform.verifyError(out, l));
        check(ItemContainerFast.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
        long base = System.nanoTime();
        int found = 0;
        for (int n = 0; n < 150; n++) found += sameAsTheGame(base + n);
        check(found > 1000, "the searches found something: " + found);
        System.out.println("ItemContainerFastTest ok");
    }

    /** What a filter does besides answering: nothing, take the item out of its container, or put one more item in. */
    private enum Filter { PLAIN, TAKES_OUT, PUTS_IN }

    private static final String[] TYPES = {"Axe", "Saw", "Nail", "Bag"}, ASKED = {"Axe", "Base.Saw", "Other.Nail", "Base.Bag.x", ".Axe", "None", "Base"};
    private static final ItemTag[] TAGS = {ItemTag.AMMO, ItemTag.AWL, ItemTag.BLADE};

    private static int sameAsTheGame(long seed) throws Exception {
        int found = 0;
        for (Filter f : Filter.values()) {
            int asked = new Random(seed).nextInt(1 << 20);
            for (int op = 0; op < 11; op++) {
                Inventory game = new Inventory(seed, op >= 8 && seed % 2 == 0), ours = new Inventory(seed, op >= 8 && seed % 2 == 0);
                if (op >= 9) for (Inventory i : new Inventory[] {game, ours}) i.dropEmptyPlaces();   // these two do not expect an empty place, and the game throws there too
                String want = result(game, op, asked, f, false), got = result(ours, op, asked, f, true);
                check(want.equals(got), "seed " + seed + " search " + op + " filter " + f + ": the game gives " + want + ", ours " + got);
                check(game.contents().equals(ours.contents()), "seed " + seed + " search " + op + " filter " + f + ": the containers differ afterwards");
                if (!want.equals("null") && !want.equals("0") && !want.equals("[]")) found++;
            }
        }
        return found;
    }

    private static String result(Inventory v, int op, int asked, Filter kind, boolean ours) {
        ItemContainer c = v.root;
        boolean[] added = {false};
        Predicate<InventoryItem> p = item -> {
            boolean yes = v.chosen.contains(v.number.get(item));
            if (yes && kind == Filter.TAKES_OUT) v.home.get(item).items.remove(item);
            if (yes && kind == Filter.PUTS_IN && !added[0]) { added[0] = true; v.home.get(item).items.add(v.spare); }
            return yes;
        };
        Comparator<InventoryItem> better = Comparator.comparingInt(item -> v.number.get(item) % 7);   // many draws: the first one wins
        int some = 1 + asked % 5;
        boolean inBags = asked % 3 != 0, whole = asked % 2 == 0;
        String type = ASKED[asked % ASKED.length];
        ItemTag tag = TAGS[asked % TAGS.length];
        try {
            return switch (op) {
                case 0 -> "" + (ours ? ItemContainerFast.getCount(c, p) : c.getCount(p));
                case 1 -> "" + (ours ? ItemContainerFast.getCountRecurse(c, p) : c.getCountRecurse(p));
                case 2 -> v.name(ours ? ItemContainerFast.getFirstRecurse(c, p) : c.getFirstRecurse(p));
                case 3 -> v.names(ours ? ItemContainerFast.getSomeRecurse(c, p, some, new ArrayList<>()) : c.getSomeRecurse(p, some, new ArrayList<>()));
                case 4 -> v.names(ours ? ItemContainerFast.getAllRecurse(c, p, new ArrayList<>()) : c.getAllRecurse(p, new ArrayList<>()));
                case 5 -> v.name(ours ? ItemContainerFast.getBest(c, p, better) : c.getBest(p, better));
                case 6 -> v.name(ours ? ItemContainerFast.getBestRecurse(c, p, better) : c.getBestRecurse(p, better));
                case 7 -> "" + (ours ? ItemContainerFast.getUsesRecurse(c, p) : c.getUsesRecurse(p));
                case 8 -> v.name(ours ? ItemContainerFast.findItem(c, "x", (String x, InventoryItem i) -> p.test(i), inBags) : c.findItem("x", (String x, InventoryItem i) -> p.test(i), inBags));
                case 9 -> v.name(ours ? ItemContainerFast.getItemFromType(c, type, null, false, whole, inBags) : c.getItemFromType(type, null, false, whole, inBags));
                default -> v.name(ours ? ItemContainerFast.getItemFromTag(c, tag, null, false, whole, inBags) : c.getItemFromTag(tag, null, false, whole, inBags));
            };
        } catch (RuntimeException e) { return e.getClass().getSimpleName(); }   // where the game throws, so do we
    }

    /** A container with bags in bags, empty places and a bag listed twice; the same seed gives the same one. */
    private static final class Inventory {
        final ItemContainer root = new ItemContainer();
        final Map<InventoryItem, Integer> number = new IdentityHashMap<>();
        final Map<InventoryItem, ItemContainer> home = new IdentityHashMap<>();
        final List<ItemContainer> all = new ArrayList<>();
        final HashSet<Integer> chosen = new HashSet<>();
        final InventoryItem spare;
        private final Random r;
        private final boolean bagsWithoutInside;

        Inventory(long seed, boolean bagsWithoutInside) throws Exception {
            r = new Random(seed);
            this.bagsWithoutInside = bagsWithoutInside;
            fill(root, 0);
            spare = item(InventoryItem.class, root);
            int share = 1 + r.nextInt(6);
            for (int i = 0; i < number.size() - 1; i++) if (r.nextInt(share) == 0) chosen.add(i);   // the spare one is never chosen
        }

        private void fill(ItemContainer c, int depth) throws Exception {
            all.add(c);
            for (int i = r.nextInt(depth == 0 ? 14 : 7); i > 0; i--) {
                int what = r.nextInt(10);
                if (what == 0) { c.items.add(null); continue; }
                if (what == 1 && !c.items.isEmpty()) { c.items.add(c.items.get(r.nextInt(c.items.size()))); continue; }   // the same item again
                if (what < 5 && depth < 3) {
                    InventoryItem bag = item(InventoryContainer.class, c);
                    c.items.add(bag);
                    if (bagsWithoutInside && r.nextInt(3) == 0) continue;
                    ItemContainer inside = new ItemContainer();
                    Game.poke(InventoryContainer.class, "container", bag, inside);
                    fill(inside, depth + 1);
                } else c.items.add(item(what < 7 ? DrainableComboItem.class : InventoryItem.class, c));
            }
        }

        private InventoryItem item(Class<? extends InventoryItem> kind, ItemContainer in) throws Exception {
            InventoryItem i = (InventoryItem) ModScanTest.unsafe().allocateInstance(kind);
            String type = TYPES[r.nextInt(TYPES.length)];
            Game.poke(InventoryItem.class, "type", i, type);
            Game.poke(InventoryItem.class, "module", i, "Base");
            Game.poke(InventoryItem.class, "fullType", i, "Base." + type);
            Game.poke(InventoryItem.class, "uses", i, r.nextInt(9));
            Game.poke(InventoryItem.class, "broken", i, r.nextInt(4) == 0);
            Item script = (Item) ModScanTest.unsafe().allocateInstance(Item.class);
            var tags = new HashSet<ItemTag>();
            for (ItemTag t : TAGS) if (r.nextInt(4) == 0) tags.add(t);
            Game.poke(Item.class, "itemTags", script, tags);
            i.setScriptItem(script);
            number.put(i, number.size());
            home.put(i, in);
            return i;
        }

        void dropEmptyPlaces() { for (ItemContainer c : all) c.items.removeIf(java.util.Objects::isNull); }

        String name(InventoryItem i) { return i == null ? "null" : "item " + number.get(i); }

        String names(List<InventoryItem> items) { return items.stream().map(this::name).toList().toString(); }

        List<String> contents() { return all.stream().map(c -> names(c.items)).toList(); }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("itemContainer: " + what); }
}
