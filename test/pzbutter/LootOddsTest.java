package pzbutter;

import java.util.List;
import java.util.function.Consumer;
import zombie.Lua.LuaManager;
import zombie.inventory.ItemContainer;
import zombie.inventory.ItemPickerJava;
import zombie.scripting.ScriptManager;
import zombie.scripting.objects.Item;
import zombie.scripting.objects.ItemType;

/** lootOddsFast: a kept category counts only while everything the game's getLootType reads is unchanged. */
public final class LootOddsTest {
    private LootOddsTest() {}

    public static void run() throws Exception {
        sameOddsAsTheGame();
        rewritesApply();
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

    /** The game's classes are not patched here, so getActualSpawnChance is the game's own answer. */
    private static void sameOddsAsTheGame() throws Exception {
        boolean was = LootOdds.guard.on;
        LootOdds.guard.on = true;
        LootOdds.resetForTest();
        // the sandbox options read a file of the game when they are first used
        var workdir = zombie.ZomboidFileSystem.class.getDeclaredField("workdir");
        workdir.setAccessible(true);
        var media0 = (zombie.ZomboidFileSystem.PZFolder) workdir.get(zombie.ZomboidFileSystem.instance);
        java.io.File before = media0.canonicalFile;
        var root = zombie.ZomboidFileSystem.instance.base;
        java.io.File game = new java.io.File(System.getProperty("pz.game", System.getenv("PZ_GAME")));
        java.io.File mediaDir = new java.io.File(game, "media").getCanonicalFile();   // on the build server a link to another folder
        if (before == null) media0.set(mediaDir);
        if (root.canonicalFile == null) root.set(mediaDir.getParentFile());
        if (LuaManager.thread == null) {
            LuaManager.env = LuaManager.platform.newTable();
            LuaManager.thread = new se.krka.kahlua.vm.KahluaThread(LuaManager.platform, LuaManager.env);
        }
        ScriptManager scripts = ScriptManager.instance;
        var saved = new java.util.HashMap<java.lang.reflect.Field, Float>();
        try {
            float v = 0.1f;   // every category gets its own number, one of them 0 (that loot is switched off)
            for (var f : ItemPickerJava.class.getDeclaredFields()) {
                if (f.getType() != float.class || !f.getName().endsWith("LootModifier")) continue;
                f.setAccessible(true);
                saved.put(f, f.getFloat(null));
                f.setFloat(null, f.getName().startsWith("media") ? 0f : (v += 0.37f));
            }
            String[] categories = {null, "Food", "Tool", "ToolWeapon", "Material", "Cooking", "Gardening", "FirstAid", "VehicleMaintenance", "Fishing", "Ammo", "Bag",
                "Memento", "SkillBook", "RecipeResource", "Junk"};
            ItemType[] types = {ItemType.NORMAL, ItemType.FOOD, ItemType.WEAPON, ItemType.LITERATURE, ItemType.CLOTHING, ItemType.CONTAINER, ItemType.KEY, ItemType.DRAINABLE};
            var media = Item.class.getDeclaredField("recordedMediaCat");
            media.setAccessible(true);
            var rolls = new java.util.ArrayList<ItemPickerJava.ItemPickerItem>();
            for (String c : categories) for (ItemType t : types) for (int kind = 0; kind < 4; kind++) {
                Item i = item();
                i.displayCategory = c;
                i.setItemType(t);
                i.setRanged(kind == 1);
                if (kind == 2) i.setDaysFresh(4);
                if (kind == 3) { media.set(i, "CDs"); i.medical = c == null; }
                var roll = new ItemPickerJava.ItemPickerItem();
                roll.itemName = "loot.i" + rolls.size();
                roll.chance = 0.3f + rolls.size() * 0.01f;
                ScriptBucketCollectionBridge.putFullType(scripts, roll.itemName, i);
                rolls.add(roll);
            }
            var box = new ItemContainer();
            var seen = new java.util.HashSet<Float>();
            for (int round = 0; round < 4; round++) {   // first worked out, then kept; then the same with the notes on the entries
                if (round == 2) LootOdds.testStore = new java.util.IdentityHashMap<>();
                for (var roll : rolls) for (float density : new float[] {0f, 17.5f}) for (boolean junk : new boolean[] {false, true}) {
                    float stock = ItemPickerJava.getActualSpawnChance(roll, null, box, density, junk), ours = LootOdds.chance(roll, box, null, density, junk);
                    assert Float.floatToRawIntBits(stock) == Float.floatToRawIntBits(ours) : roll.itemName + " " + density + " " + junk + ": game " + stock + ", ours " + ours;
                    Item i = scripts.FindItem(roll.itemName);
                    if (LootOdds.type(i) == null) LootOdds.keep(i, ItemPickerJava.getLootType(i));   // what the getLootType hook does
                    assert ItemPickerJava.getLootType(i).equals(LootOdds.type(i));
                    seen.add(stock);
                }
            }
            assert LootOdds.testStore.size() == rolls.size() : "a note on each entry";
            var first = rolls.get(1);
            Item its = scripts.FindItem(first.itemName);
            assert LootOdds.find(scripts, first.itemName, first) == its && LootOdds.find(scripts, new String(first.itemName), first) == its : "kept, and by the game for another text";
            its.displayCategory = "Junk";   // a mod changes the item later
            assert Float.floatToRawIntBits(ItemPickerJava.getActualSpawnChance(first, null, box, 0f, false)) == Float.floatToRawIntBits(LootOdds.chance(first, box, null, 0f, false)) : "a changed item is worked out again";
            var removal = zombie.SandboxOptions.instance.lootItemRemovalList;
            String none = removal.getValue();
            try {
                removal.setValue("x," + first.itemName);
                assert ItemPickerJava.getActualSpawnChance(first, null, box, 0f, false) == 0f && LootOdds.chance(first, box, null, 0f, false) == 0f : "on the removal list now";
            } finally { removal.setValue(none); }
            assert LootOdds.chance(first, box, null, 0f, false) == ItemPickerJava.getActualSpawnChance(first, null, box, 0f, false) : "and off it again";
            assert seen.size() > rolls.size() && seen.contains(0f) : "the cases differ: " + seen.size();
            var unknown = new ItemPickerJava.ItemPickerItem();
            unknown.itemName = "loot.missing";
            assert Float.isNaN(LootOdds.chance(unknown, box, null, 0f, false)) : "an unknown item is left to the game";
        } finally {
            for (var e : saved.entrySet()) e.getKey().setFloat(null, e.getValue());
            media0.canonicalFile = before;
            LootOdds.guard.on = was;
            LootOdds.resetForTest();
        }
    }

    private static void rewritesApply() throws Exception {
        ClassLoader cl = LootOddsTest.class.getClassLoader();
        var cf = FastTransform.classFile(cl);
        byte[] entry = LootOdds.entryField(cl.getResourceAsStream(LootOdds.ENTRY + ".class").readAllBytes(), cl);
        assert entry != null && cf.parse(entry).fields().stream().anyMatch(f -> f.fieldName().equalsString(LootOdds.FIELD));
        assert LootOdds.entryField(entry, cl) == null : "one field";
        byte[] rolls = LootOdds.rolls(cl.getResourceAsStream(LootOdds.PICKER + ".class").readAllBytes(), cl);
        assert rolls != null && cf.verify(rolls).isEmpty() : rolls == null ? "not applied" : cf.verify(rolls).toString();
        int find = 0, begin = 0;
        for (var m : cf.parse(rolls).methods()) if (m.code().isPresent()) for (var e : m.code().get())
            if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/LootOdds")) { if (i.name().equalsString("find")) find++; else begin++; }
        assert find == 2 && begin == 2 : find + " " + begin;
    }

    private static Item item() {
        Item i = new Item();
        i.name = "Apple";
        i.displayCategory = "Food";
        i.setItemType(ItemType.FOOD);
        return i;
    }
}
