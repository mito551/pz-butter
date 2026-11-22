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
        paramGetMatchesComputeIfAbsent();
        paramMemoRewrites();
        ragdollLiveCounts();
        ragdollZeroAnswersFalse();
        ragdollWithControllerStock();
        ragdollRewrites();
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

    static void paramGetMatchesComputeIfAbsent() {
        java.util.IdentityHashMap<Object, Object> a = new java.util.IdentityHashMap<>(), b = new java.util.IdentityHashMap<>();
        Object k1 = new Object(), k2 = new Object(), k3 = new Object();
        java.util.function.Supplier<Object> sup = () -> "v";
        java.util.function.Supplier<Object> nul = () -> null;
        for (Object k : new Object[] {k1, k2, k1}) {
            assert ZombieMemo.paramGet(a, k, sup).equals(b.computeIfAbsent(k, x -> sup.get()));
        }
        assert ZombieMemo.paramGet(a, k3, nul) == null && b.computeIfAbsent(k3, x -> nul.get()) == null;
        assert a.equals(b) && !a.containsKey(k3) : "a null supplier result is not stored";
        int[] calls = {0};
        ZombieMemo.paramGet(a, k1, () -> { calls[0]++; return "x"; });
        assert calls[0] == 0 : "a hit does not call the supplier";
    }

    static void paramMemoRewrites() throws Exception {
        byte[] get = FastTest.bytes("zombie/ai/State$Param.class");
        byte[] tr = ZombieRewrites.paramGet(get, ClassLoader.getSystemClassLoader());
        assert tr != null && count(tr, "pzbutter/ZombieMemo.paramGet") == 1 : "get(character, supplier) routed";
        assert ZombieRewrites.paramGet(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
        byte[] zom = FastTest.bytes("zombie/characters/IsoZombie.class");
        Settings.load(SelfTest.write("enabled=true\necsLookupFast=false\n"));
        assert ZombieRewrites.paramMemo(zom, ClassLoader.getSystemClassLoader()) == null : "needs ecsLookupFast";
        Settings.load(SelfTest.write("enabled=true\necsLookupFast=true\n"));
        byte[] z2 = ZombieRewrites.paramMemo(zom, ClassLoader.getSystemClassLoader());
        assert z2 != null;
        var m = java.lang.classfile.ClassFile.of().parse(z2);
        assert m.fields().stream().filter(f -> f.fieldName().stringValue().startsWith("pzb$param")).count() == 2 : "two fields";
        assert m.methods().stream().anyMatch(x -> x.methodName().equalsString("getStateMachineParams") && x.methodType().equalsString("(Ljava/lang/Class;)Ljava/util/Map;"));
        assert ZombieRewrites.paramMemo(z2, ClassLoader.getSystemClassLoader()) == null : "already there";
        Settings.load(SelfTest.write("enabled=true\n"));
    }

    static void ragdollLiveCounts() {
        int base = ZombieMemo.RAGDOLL_LIVE.get();
        Object c = new Object(), c2 = new Object();
        ZombieMemo.ragdollChanged(c, null);
        assert ZombieMemo.RAGDOLL_LIVE.get() == base + 1 : "null -> c";
        ZombieMemo.ragdollChanged(c2, c);
        assert ZombieMemo.RAGDOLL_LIVE.get() == base + 1 : "c -> c2";
        ZombieMemo.ragdollChanged(null, c2);
        assert ZombieMemo.RAGDOLL_LIVE.get() == base : "c -> null";
        ZombieMemo.ragdollChanged(null, null);
        assert ZombieMemo.RAGDOLL_LIVE.get() == base : "null -> null";
    }

    static void ragdollZeroAnswersFalse() { assert ZombieMemo.ragdollAnswer(0) == 0; }

    static void ragdollWithControllerStock() { assert ZombieMemo.ragdollAnswer(1) == -1 && ZombieMemo.ragdollAnswer(5) == -1; }

    static void ragdollRewrites() {
        byte[] ap = FastTest.bytes("zombie/core/skinnedmodel/animation/AnimationPlayer.class");
        byte[] a2 = ZombieRewrites.ragdollWrites(ap, ClassLoader.getSystemClassLoader());
        assert a2 != null && count(a2, "pzbutter/ZombieMemo.ragdollChanged") == 2 : "both writers report";
        byte[] gc = FastTest.bytes("zombie/characters/IsoGameCharacter.class");
        byte[] g2 = ZombieRewrites.ragdollGate(gc, ClassLoader.getSystemClassLoader());
        assert g2 != null && count(g2, "pzbutter/ZombieMemo.ragdollNone") == 3 : "three questions gated";
        assert ZombieRewrites.ragdollWrites(gc, ClassLoader.getSystemClassLoader()) == null && ZombieRewrites.ragdollGate(ap, ClassLoader.getSystemClassLoader()) == null;
    }
}
