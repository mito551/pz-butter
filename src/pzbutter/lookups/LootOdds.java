package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.concurrent.ConcurrentHashMap;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.SandboxOptions;
import zombie.characters.IsoGameCharacter;
import zombie.inventory.ItemContainer;
import zombie.inventory.ItemPickerJava;
import zombie.iso.IsoGridSquare;
import zombie.scripting.ScriptManager;
import zombie.scripting.objects.AmmoType;
import zombie.scripting.objects.Item;
import zombie.scripting.objects.ItemType;

/**
 * lootOddsFast: what a container roll works out again for every item it could hold. The game looks the item up by name four times
 * and finds its loot category with some twenty comparisons and tag lookups. Measured 2026-12-23 (Muldraugh, 350 mods): 1.65 ms per
 * container, a third of it name lookups, a quarter the category. Here each entry of a loot list keeps its item, the item's category and
 * whether the sandbox removes it, and what the square's region leaves over time is worked out once per container. The
 * odds are the game's own: same numbers, same order of arithmetic, and no random number is drawn here.
 */
@On(Threads.Kind.ANY)
public final class LootOdds {
    private LootOdds() {}

    public static final Guard guard = Guard.auto("lootOddsFast");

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

    // ---- what a loot list's entry stands for, kept on the entry itself ----

    private static final String[] LOOT_TYPES = {
        "Other", "Generator", "Memento", "Medical", "Mechanics", "Material", "Farming", "Tool",
        "Cookware", "SurvivalGears", "CannedFood", "Food", "Ammo", "Weapon", "RangedWeapon",
        "Key", "Container", "SkillBook", "RecipeResource", "Literature", "Clothing", "Media"
    };

    private static int typeCodeOf(String t) {
        if (t == null) return 0;
        for (int i = 1; i < LOOT_TYPES.length; i++) if (LOOT_TYPES[i].equals(t)) return i;
        return 0;
    }

    /** An entry's item with its category, and whether the sandbox's removal list names it. Dropped when scripts are loaded again. */
    static final class Entry {
        final long gen, counts;
        final String name;
        final Item script;
        final Kept kept;
        final String removalList;
        final boolean removed;
        final int typeCode;
        final boolean moreWhenNoZombies;
        final boolean ignoreZombieDensity;
        /** Roll epoch at which this entry was already verified (avoids re-checking counts/fits/removalList on every item in the same roll). */
        int verifiedEpoch;
        Entry(long gen, long counts, String name, Item script, Kept kept, String removalList, boolean removed, int verifiedEpoch) {
            this.gen = gen; this.counts = counts; this.name = name; this.script = script;
            this.kept = kept; this.removalList = removalList; this.removed = removed; this.verifiedEpoch = verifiedEpoch;
            this.typeCode = kept == null ? 0 : typeCodeOf(kept.type);
            this.moreWhenNoZombies = script != null && script.hasTag(zombie.scripting.objects.ItemTag.MORE_WHEN_NO_ZOMBIES);
            this.ignoreZombieDensity = script != null && script.ignoreZombieDensity();
        }
    }

    static final String ENTRY = "zombie/inventory/ItemPickerJava$ItemPickerItem", PICKER = "zombie/inventory/ItemPickerJava", FIELD = "pzb$loot";

    private static final class H {
        static final java.lang.invoke.VarHandle SLOT = slot();   // null: the class has no such field (rewrite missed, or a test)
        private static java.lang.invoke.VarHandle slot() {
            try { ItemPickerJava.ItemPickerItem.class.getField(FIELD); } catch (Throwable t) { return null; }
            return Game.field(ItemPickerJava.ItemPickerItem.class, FIELD, Object.class);
        }
    }
    static java.util.Map<Object, Object> testStore;   // tests: in place of the field

    // Per-container roll state (zero Roll allocation; hoists ScriptPatches.counts, removalList, noZombies, and loot modifiers once per container).
    private static Thread rollThread;
    private static int rollEpoch;
    private static long rollGen, rollCounts;
    private static String rollRemovalList;
    private static boolean rollNoZombies;
    private static final float[] rollMods = new float[LOOT_TYPES.length];
    private static int rollModsMask;
    private static IsoGridSquare rollSquare;
    private static float rollOverTime, rollNullOverTime;
    private static boolean rollOverTimeValid, rollNullOverTimeValid;
    private static ItemPickerJava.ItemPickerItem lastPickerItem;
    private static Entry lastEntry;

    private static float modifierFor(Entry e, boolean inRoll) {
        if (!inRoll) return ItemPickerJava.getLootModifierFromType(e.kept.type);
        int code = e.typeCode;
        int bit = 1 << code;
        if ((rollModsMask & bit) != 0) return rollMods[code];
        float v = ItemPickerJava.getLootModifierFromType(e.kept.type);
        rollMods[code] = v;
        rollModsMask |= bit;
        return v;
    }

    /** The entry's note, made or renewed; null when there is nowhere to keep it. */
    private static Entry entry(ItemPickerJava.ItemPickerItem item, boolean inRoll) throws Exception {
        if (H.SLOT == null && testStore == null) return null;
        String name = item.itemName;
        if (inRoll && item == lastPickerItem && lastEntry != null && lastEntry.name == name && lastEntry.verifiedEpoch == rollEpoch) {
            return lastEntry;
        }
        Object o = testStore != null ? testStore.get(item) : H.SLOT.get(item);
        if (inRoll && o instanceof Entry e && e.name == name && e.verifiedEpoch == rollEpoch) {
            lastPickerItem = item;
            lastEntry = e;
            return e;
        }
        ScriptManager m = ScriptManager.instance;
        long gen, counts;
        String list;
        if (inRoll) {
            gen = rollGen; counts = rollCounts; list = rollRemovalList;
        } else {
            gen = ScriptPatches.gen;
            counts = ScriptPatches.counts(m, ScriptPatches.itemsMemo(m));
            list = SandboxOptions.instance.lootItemRemovalList.getValue();
        }
        if (o instanceof Entry e && e.name == name && e.gen == gen && e.counts == counts && e.removalList == list && (e.script == null || e.kept.fits(e.script))) {
            if (inRoll) { e.verifiedEpoch = rollEpoch; lastPickerItem = item; lastEntry = e; }
            return e;
        }
        Item script = m.FindItem(name);
        SandboxOptions box = SandboxOptions.instance;
        Entry e = new Entry(gen, counts, name, script, script == null ? null : Kept.of(script, ItemPickerJava.getLootType(script)), list,
            script != null && (box.lootItemRemovalListContains(name) || box.lootItemRemovalListContains(ScriptManager.getItemName(name))),
            inRoll ? rollEpoch : 0);
        if (testStore != null) testStore.put(item, e); else H.SLOT.set(item, e);
        if (inRoll) { lastPickerItem = item; lastEntry = e; }
        return e;
    }

    /** ScriptManager.FindItem(name) for the entry whose name it is. Public: the rewritten loot rolls call it. */
    public static Item find(ScriptManager m, String name, ItemPickerJava.ItemPickerItem item) {
        if (guard.on && item != null && name == item.itemName && m == ScriptManager.instance) try {
            boolean inRoll = rollThread != null && rollThread == Thread.currentThread();
            Entry e = entry(item, inRoll);
            if (e != null) return e.script;
        } catch (Throwable t) { guard.fail(t); }
        return m.FindItem(name);
    }

    /** A container's roll begins: nothing is carried over from another one. Public: the rewritten loot rolls call it. */
    public static void begin() {
        rollOverTimeValid = false;
        rollNullOverTimeValid = false;
        rollSquare = null;
        rollModsMask = 0;
        lastPickerItem = null;
        lastEntry = null;
        try {
            ScriptManager m = ScriptManager.instance;
            SandboxOptions box = SandboxOptions.instance;
            if (m != null && box != null && box.lootItemRemovalList != null) {
                rollGen = ScriptPatches.gen;
                rollCounts = ScriptPatches.counts(m, ScriptPatches.itemsMemo(m));
                rollRemovalList = box.lootItemRemovalList.getValue();
                rollNoZombies = box.zombies.getValue() == 6 || box.zombieConfig.populationMultiplier.getValue() == 0.0;
                if (++rollEpoch == 0) rollEpoch = 1;
                rollThread = Thread.currentThread();
                return;
            }
        } catch (Throwable ignored) {}
        rollThread = null;
    }

    private static float overTime(SandboxOptions box, IsoGridSquare square, boolean inRoll) {
        if (square == null) {
            if (inRoll && rollNullOverTimeValid) return rollNullOverTime;
            float f = box.getCurrentLootMultiplier();
            if (inRoll) { rollNullOverTime = f; rollNullOverTimeValid = true; }
            return f;
        }
        if (rollOverTimeValid && rollSquare == square && rollThread == Thread.currentThread()) return rollOverTime;
        float f = box.getCurrentLootMultiplier(square);
        if (inRoll || hooked()) {
            rollSquare = square;
            rollOverTime = f;
            rollOverTimeValid = true;
            if (rollThread == null) rollThread = Thread.currentThread();
        }
        return f;
    }

    private static Boolean hooked;

    /** The loot rolls call begin(). Asked from inside one of them, so their class is loaded and its rewrite has run. */
    private static boolean hooked() {
        Boolean h = hooked;
        return h != null ? h : (hooked = FastTransform.applied.contains("lootOddsFast|" + PICKER));
    }

    /** getActualSpawnChance with one lookup, or NaN: the game works it out (unknown items, and any error). */
    public static float chance(ItemPickerJava.ItemPickerItem item, ItemContainer container, IsoGameCharacter character, float zombieDensity, boolean junk) {
        if (!guard.on) return Float.NaN;
        try {
            boolean inRoll = rollThread != null && rollThread == Thread.currentThread();
            SandboxOptions box = SandboxOptions.instance;
            Entry e = entry(item, inRoll);
            Item script = e != null ? e.script : ScriptManager.instance.FindItem(item.itemName);
            if (script == null) return Float.NaN;
            boolean removed = e != null ? e.removed : box.lootItemRemovalListContains(item.itemName) || box.lootItemRemovalListContains(ScriptManager.getItemName(item.itemName));
            float modifier = removed ? 0.0F : (e != null ? modifierFor(e, inRoll) : ItemPickerJava.getLootModifierFromType(ItemPickerJava.getLootType(script)));
            if (junk && modifier > 0.0F) modifier = 1.0F;
            if (modifier == 0.0F) return 0.0F;
            float baseMul;
            if (inRoll && e != null) {
                baseMul = junk ? 1.4F : 1.0F;
                if (rollNoZombies && e.moreWhenNoZombies) baseMul *= 2.0F;
            } else {
                baseMul = ItemPickerJava.getBaseChanceMultiplier(character, junk, script);
            }
            float base = item.chance * baseMul;
            float density = (e != null) ? (!junk && !e.ignoreZombieDensity ? zombieDensity : 0.0F)
                : ItemPickerJava.getAdjustedZombieDensity(zombieDensity, script, junk);
            return (base * 100.0F * modifier + density) * overTime(box, container.getSourceGrid(), inRoll);
        } catch (Throwable t) { guard.fail(t); return Float.NaN; }
    }

    // ---- the rewrites ----

    /** The entry class with a field for its note. */
    static byte[] entryField(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, ENTRY);
        if (m == null || m.fields().stream().anyMatch(f -> f.fieldName().equalsString(FIELD))) return Miss.because("LootOdds.entryField: another class, or done already");
        return FastTransform.classFile(loader).transformClass(m, java.lang.classfile.ClassTransform.endHandler(cb ->
            cb.withField(FIELD, ConstantDescs.CD_Object, ClassFile.ACC_PUBLIC | ClassFile.ACC_TRANSIENT | ClassFile.ACC_SYNTHETIC)));
    }

    private static boolean isRoll(MethodModel x) {
        String n = x.methodName().stringValue();
        return (n.equals("doRollItemInternal") || n.equals("rollContainerItemInternal")) && x.code().isPresent()
            && x.code().get().elementStream().anyMatch(LootOdds::isFind);
    }

    private static boolean isFind(CodeElement e) {
        return e instanceof InvokeInstruction i && i.name().equalsString("FindItem") && i.type().equalsString("(Ljava/lang/String;)Lzombie/scripting/objects/Item;");
    }

    /**
     * Both loot rolls: begin() at the start, and the first FindItem of each item, which follows {@code item.itemName}, asks the entry.
     * Null unless each of the two methods has exactly one such call.
     */
    static byte[] rolls(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, PICKER);
        if (m == null) return Miss.because("LootOdds.rolls: another class");
        int[] found = new int[2];
        for (MethodModel x : m.methods()) if (isRoll(x)) { found[0]++; found[1] += (int) x.code().get().elementStream().filter(LootOdds::isFind).count(); }
        if (found[0] != 2 || found[1] != 2) return Miss.because("LootOdds.rolls: " + found[1] + " calls in " + found[0] + " methods instead of 2 in 2");
        ClassDesc me = ClassDesc.of("pzbutter.LootOdds"), manager = ClassDesc.of("zombie.scripting.ScriptManager"), script = ClassDesc.of("zombie.scripting.objects.Item");
        MethodTypeDesc t = MethodTypeDesc.of(script, manager, ConstantDescs.CD_String, ClassDesc.ofInternalName(ENTRY));
        int[] swapped = new int[1];
        byte[] out = FastTransform.classFile(loader).transformClass(m, java.lang.classfile.ClassTransform.transformingMethodBodies(LootOdds::isRoll, java.lang.classfile.CodeTransform.ofStateful(() -> new java.lang.classfile.CodeTransform() {
            private int loaded = -1, entry = -1;   // the last local loaded; the local whose itemName was read last

            @Override public void atStart(java.lang.classfile.CodeBuilder b) { b.invokestatic(me, "begin", ConstantDescs.MTD_void); }

            @Override public void accept(java.lang.classfile.CodeBuilder b, CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.LoadInstruction l) loaded = l.slot();
                else if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.name().equalsString("itemName") && f.owner().asInternalName().equals(ENTRY)) entry = loaded;
                if (isFind(e) && entry >= 0) { swapped[0]++; b.aload(entry).invokestatic(me, "find", t); } else b.with(e);
            }
        })));
        if (swapped[0] != 2) return Miss.because("LootOdds.rolls: the entry of " + (2 - swapped[0]) + " calls is unknown");
        return out;
    }

    static void resetForTest() {
        kept.clear(); keptGen = ScriptPatches.gen; testStore = null;
        rollThread = null; rollSquare = null; rollOverTimeValid = false; rollNullOverTimeValid = false;
        rollModsMask = 0; lastPickerItem = null; lastEntry = null;
        if (++rollEpoch == 0) rollEpoch = 1;
    }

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
