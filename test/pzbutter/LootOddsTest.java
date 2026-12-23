package pzbutter;

import java.util.List;
import java.util.function.Consumer;
import zombie.scripting.objects.Item;
import zombie.scripting.objects.ItemType;

/** lootOddsFast: a kept category counts only while everything the game's getLootType reads is unchanged. */
public final class LootOddsTest {
    private LootOddsTest() {}

    public static void run() {
        boolean was = LootOdds.guard.on;
        LootOdds.guard.on = true;
        try {
            LootOdds.resetForTest();
            Item i = item();
            assert LootOdds.type(i) == null && LootOdds.type(null) == null : "nothing kept: the game answers";
            LootOdds.keep(i, "Food");
            assert "Food".equals(LootOdds.type(i)) : "kept";
            assert LootOdds.type(item()) == null : "another item has its own answer";
            List<Consumer<Item>> edits = List.of(x -> x.name = "Other", x -> x.displayCategory = "Tool", x -> x.setItemType(ItemType.WEAPON),
                x -> x.capacity = 5, x -> x.setDaysFresh(3), x -> x.medical = true, x -> x.mechanicsItem = true, x -> x.survivalGear = true,
                x -> x.setRanged(true), x -> x.cannedFood = true, x -> x.getTags().add(null));
            for (int n = 0; n < edits.size(); n++) {
                Item e = item();
                LootOdds.keep(e, "Food");
                edits.get(n).accept(e);
                assert LootOdds.type(e) == null : "edit " + n + " must ask the game again";
            }
            ScriptPatches.bumpGen();
            assert LootOdds.type(i) == null : "scripts loaded again";
            LootOdds.guard.on = false;
            LootOdds.keep(i, "Food");
            LootOdds.guard.on = true;
            assert LootOdds.type(i) == null : "off keeps nothing";
        } finally { LootOdds.guard.on = was; LootOdds.resetForTest(); }
    }

    private static Item item() {
        Item i = new Item();
        i.name = "Apple";
        i.displayCategory = "Food";
        i.setItemType(ItemType.FOOD);
        return i;
    }
}
