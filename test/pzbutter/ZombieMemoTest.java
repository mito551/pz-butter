package pzbutter;

import java.util.concurrent.atomic.AtomicInteger;

final class ZombieMemoTest {
    static void run() throws Exception {
        actionGroupSameObject();
        actionGroupNullNotCached();
        actionGroupOtherNamePassesThrough();
        actionGroupRewritesEverySite();
        paramsDueTable();
        emitterParamsRewrite();
        renderLastSafeVanilla();
        renderLastUnsafeWithJavaMod();
        renderLastReflectFailUnsafe();
        renderLastRewrite();
        isLocalSpTrue();
        isLocalMpInert();
    }

    static void actionGroupSameObject() {
        ZombieMemo.resetForTest();
        AtomicInteger hits = new AtomicInteger();
        Object g = new Object();
        java.util.function.Function<String, Object> reg = n -> { hits.incrementAndGet(); return g; };
        assert ZombieMemo.actionGroup("zombie", reg) == g && ZombieMemo.actionGroup("zombie", reg) == g;
        assert ZombieMemo.actionGroup("zombie-crawler", reg) == g && ZombieMemo.actionGroup("zombie-crawler", reg) == g;
        assert hits.get() == 2 : "one registry hit per cached name: " + hits;
    }

    static void actionGroupNullNotCached() {
        ZombieMemo.resetForTest();
        AtomicInteger hits = new AtomicInteger();
        java.util.function.Function<String, Object> reg = n -> { hits.incrementAndGet(); return null; };
        assert ZombieMemo.actionGroup("zombie", reg) == null && ZombieMemo.actionGroup("zombie", reg) == null;
        assert hits.get() == 2 : "null answers ask again";
    }

    static void actionGroupOtherNamePassesThrough() {
        ZombieMemo.resetForTest();
        AtomicInteger hits = new AtomicInteger();
        java.util.function.Function<String, Object> reg = n -> { hits.incrementAndGet(); return n; };
        assert "player".equals(ZombieMemo.actionGroup("player", reg)) && "player".equals(ZombieMemo.actionGroup("player", reg));
        assert hits.get() == 2 : "other names are never stored";
    }

    static void actionGroupRewritesEverySite() throws Exception {
        byte[] orig = FastTest.bytes("zombie/characters/IsoZombie.class");
        byte[] tr = ZombieRewrites.actionGroup(orig, ClassLoader.getSystemClassLoader());
        assert tr != null : "IsoZombie has the call";
        assert count(orig, "zombie/characters/action/ActionGroup.getActionGroup") > 0;
        assert count(tr, "zombie/characters/action/ActionGroup.getActionGroup") == 0 : "no stock call left";
        assert count(tr, "pzbutter/ZombieMemo.actionGroup") == count(orig, "zombie/characters/action/ActionGroup.getActionGroup") : "one swap per site";
        assert ZombieRewrites.actionGroup(tr, ClassLoader.getSystemClassLoader()) == null : "already rewritten: untouched";
        assert ZombieRewrites.actionGroup(FastTest.bytes("zombie/characters/IsoPlayer.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    private static long count(byte[] cls, String ownerDotName) {
        var m = java.lang.classfile.ClassFile.of().parse(cls);
        return m.methods().stream().flatMap(mm -> mm.code().stream()).flatMap(c -> c.elementList().stream())
            .filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction i
                && (i.owner().asInternalName() + "." + i.name().stringValue()).equals(ownerDotName)).count();
    }

    static void isLocalSpTrue() { assert ZombieMemo.isLocalAnswer(false, false) == 1; }

    static void isLocalMpInert() {
        assert ZombieMemo.isLocalAnswer(true, false) == -1 && ZombieMemo.isLocalAnswer(false, true) == -1 && ZombieMemo.isLocalAnswer(true, true) == -1;
    }

    static void paramsDueTable() {
        for (int b = 0; b < 8; b++) {
            boolean tick = (b & 1) != 0, start = (b & 2) != 0, clear = (b & 4) != 0;
            assert ZombieMemo.paramsDue(tick, start, clear) == (tick || start || !clear) : b;
        }
        assert !ZombieMemo.paramsDue(false, false, true) : "the one skip row";
    }

    static void emitterParamsRewrite() {
        byte[] orig = FastTest.bytes("zombie/characters/IsoGameCharacter.class");
        byte[] tr = ZombieRewrites.emitterParams(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && count(tr, "zombie/audio/FMODParameterList.update") == count(orig, "zombie/audio/FMODParameterList.update") - 1 : "one site swapped";
        assert count(tr, "pzbutter/ZombiePatches.onParams") == 1;
        assert ZombieRewrites.emitterParams(tr, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        assert ZombieRewrites.emitterParams(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void renderLastSafeVanilla() {
        for (String c : new String[] {"zombie/inventory/types/HandWeapon", "zombie/inventory/types/WeaponPart", "zombie/inventory/types/Radio", "zombie/inventory/types/DrainableComboItem"})
            assert ZombieMemo.renderlastEmpty(c) : c + " renderlast is not just a return";
        assert ZombieMemo.renderDecide(java.util.Set.of("PZButter", "PZButter_Foo", "ZombieBuddy"), ZombieMemo::renderlastEmpty);
        assert !ZombieMemo.renderlastEmpty("zombie/characters/IsoGameCharacter") : "a non-empty renderlast is not empty";
    }

    static void renderLastUnsafeWithJavaMod() {
        assert !ZombieMemo.renderDecide(java.util.Set.of("PZButter", "SomeJavaMod"), c -> true);
    }

    static void renderLastReflectFailUnsafe() {
        assert !ZombieMemo.renderDecide(null, c -> true) : "unreadable mod set";
        assert !ZombieMemo.renderDecide(java.util.Set.of("PZButter"), c -> false) : "a non-empty updater";
        assert !ZombieMemo.renderlastEmpty("no/such/Class") : "reflection failure";
    }

    static void renderLastRewrite() {
        byte[] orig = FastTest.bytes("zombie/characters/IsoGameCharacter.class");
        byte[] tr = ZombieRewrites.renderLast(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && count(tr, "pzbutter/ZombieMemo.renderLastSafe") == 1 : "one gate";
        assert ZombieRewrites.renderLast(tr, ClassLoader.getSystemClassLoader()) != null : "second pass finds the same null test (one more gate)";
        assert ZombieRewrites.renderLast(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }
}
