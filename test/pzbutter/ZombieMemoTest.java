package pzbutter;

import java.util.List;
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
        renderLastSkip();
        paramGetMatchesComputeIfAbsent();
        paramMemoRewrites();
        ragdollLiveCounts();
        ragdollZeroAnswersFalse();
        ragdollWithControllerStock();
        ragdollRewrites();
        boneMemoIdentityThenEquals();
        boneMemoMissNotStored();
        boneMemoFullStillCorrect();
        boneMemoClearsOnSkinningChange();
        boneMemoNullNameStock();
        boneRewrite();
        propIdSameAsName();
        propIdGenerationClears();
        propIdRewrite();
        spotRewrite();
        statsFoldBitwiseEqual();
        statsAddOutsideLoopFalse();
        statsUnknownNameFalse();
        statsRewrite();
        satEmptyWindow();
        satWindowMatchesStock();
        nearVehicleRewrite();
        circleRejectNeverWrong();
        vehicleCullRewrite();
        memoSameAsTree();
        memoClearAndNull();
        devChecks();
        lookupRewrites();
        ecsVisitOrderMatchesIterator();
        ecsRewrites();
        surfaceWalkRewrite();
        surfaceWalkSame();
        zExtentsWidthLoopSame();
        gridSquareDirectSame();
        typedMatchesParse();
        condRewrite();
        ragdollGateNeedsWrites();
        retransformKeepsAddedMembers();
        sepBlockedPerFrame();
        edgeBitsWritersHooked();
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
        assert tr == null || verified(tr) : "tr fails the verifier";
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
            assert ZombieMemo.paramsDue(tick, start, clear) == (start || (tick && !clear)) : b;
        }
        assert !ZombieMemo.paramsDue(true, false, true) : "a silent character skips even when the tick is due (soundTickHz=0: every call)";
        assert ZombieMemo.paramsDue(false, true, true) : "a sound about to start always gets fresh values";
        assert !ZombieMemo.paramsDue(false, false, false) : "a playing sound waits for the sound tick";
    }

    static void emitterParamsRewrite() {
        byte[] orig = FastTest.bytes("zombie/characters/IsoGameCharacter.class");
        byte[] tr = ZombieRewrites.emitterParams(orig, ClassLoader.getSystemClassLoader());
        assert tr == null || verified(tr) : "tr fails the verifier";
        assert tr != null && count(tr, "zombie/audio/FMODParameterList.update") == count(orig, "zombie/audio/FMODParameterList.update") - 1 : "one site swapped";
        assert count(tr, "pzbutter/ZombiePatches.onParams") == 1;
        assert ZombieRewrites.emitterParams(tr, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        assert ZombieRewrites.emitterParams(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void renderLastSafeVanilla() {
        for (String c : new String[] {"zombie/inventory/types/HandWeapon", "zombie/inventory/types/WeaponPart", "zombie/inventory/types/Radio", "zombie/inventory/types/DrainableComboItem"})
            assert ZombieMemo.renderlastEmpty(c) : c + " renderlast is not just a return";
        assert ZombieMemo.renderDecide(null, java.util.Set.of("PZButter", "PZButter_Foo", "ZombieBuddy"), ZombieMemo::renderlastEmpty);
        assert ZombieMemo.renderDecide(List.of(), null, ZombieMemo::renderlastEmpty) : "other mods scanned, none hooks it";
        assert !ZombieMemo.renderlastEmpty("zombie/characters/IsoGameCharacter") : "a non-empty renderlast is not empty";
    }

    static void renderLastUnsafeWithJavaMod() {
        assert !ZombieMemo.renderDecide(null, java.util.Set.of("PZButter", "SomeJavaMod"), c -> true) : "not scanned: any other mod is a no";
        for (String c : new String[] {"zombie.inventory.types.Radio", "zombie.characters.IsoGameCharacter", "zombie.iso.IsoMovingObject"})
            assert !ZombieMemo.renderDecide(List.of(new ModCompat.Target(c, "renderlast", false, "x")), java.util.Set.of(), k -> true) : c;
        assert ZombieMemo.renderDecide(List.of(new ModCompat.Target("zombie.characters.IsoZombie", "update", true, "x")), java.util.Set.of(), k -> true);
    }

    static void renderLastReflectFailUnsafe() {
        assert !ZombieMemo.renderDecide(null, null, c -> true) : "unreadable mod set";
        assert !ZombieMemo.renderDecide(List.of(), java.util.Set.of("PZButter"), c -> false) : "a non-empty updater";
        assert !ZombieMemo.renderlastEmpty("no/such/Class") : "reflection failure";
    }

    /** Each reason alone lets the game's method run; without all of them it is skipped and leaves the same position behind. */
    static void renderLastSkip() throws Exception {
        var z = (zombie.characters.IsoZombie) ModScanTest.unsafe().allocateInstance(zombie.characters.IsoZombie.class);
        var chat = ModScanTest.unsafe().allocateInstance(zombie.chat.ChatElement.class);
        Game.poke(zombie.characters.IsoGameCharacter.class, "chatElement", z, chat);
        Game.poke(ZombieMemo.class, "renderSafe", null, true);
        ZombieMemo.renderGuard.on = true;
        assert ZombieMemo.nothingLast(z) : "nothing to draw";

        Game.poke(zombie.chat.ChatElement.class, "hasChatToDisplay", chat, true);
        assert !ZombieMemo.nothingLast(z) : "speech";
        Game.poke(zombie.chat.ChatElement.class, "hasChatToDisplay", chat, false);
        Game.poke(zombie.iso.IsoObject.class, "isOutlineHighlight", z, (byte) 1);
        assert !ZombieMemo.nothingLast(z) : "an outline";
        Game.poke(zombie.iso.IsoObject.class, "isOutlineHighlight", z, (byte) 0);
        zombie.core.Core.debug = true;
        assert !ZombieMemo.nothingLast(z) : "debug mode";
        zombie.core.Core.debug = false;
        Game.poke(ZombieMemo.class, "renderSafe", null, false);
        assert !ZombieMemo.nothingLast(z) : "an item may draw";
        Game.poke(ZombieMemo.class, "renderSafe", null, true);
        ZombieMemo.renderGuard.on = false;
        assert !ZombieMemo.nothingLast(z) : "off";
        ZombieMemo.renderGuard.on = true;

        // the position: the game's own method on a second zombie
        var w = (zombie.characters.IsoZombie) ModScanTest.unsafe().allocateInstance(zombie.characters.IsoZombie.class);
        Game.poke(zombie.characters.IsoGameCharacter.class, "chatElement", w, chat);
        for (var o : new zombie.characters.IsoZombie[] {z, w}) {
            o.def = new zombie.iso.sprite.IsoSpriteInstance();
            o.def.offX = 0.25f; o.def.offZ = 0.5f;
            o.offsetX = 32f; o.offsetY = 96f;
            Game.poke(zombie.iso.IsoMovingObject.class, "x", o, 10801.4f); Game.poke(zombie.iso.IsoMovingObject.class, "y", o, 9402.7f); Game.poke(zombie.iso.IsoMovingObject.class, "z", o, 1f);
        }
        assert ZombieMemo.nothingLast(z);
        w.renderlast();
        assert z.sx != 0f && z.sx == w.sx && z.sy == w.sy : z.sx + " " + z.sy + ", stock " + w.sx + " " + w.sy;
        z.sx = 5f;
        assert ZombieMemo.nothingLast(z) && z.sx == 5f : "a known position stays";
        Game.poke(ZombieMemo.class, "renderSafe", null, (Object) null);
        ZombieMemo.renderGuard.on = false;
    }

    static void renderLastRewrite() {
        byte[] orig = FastTest.bytes("zombie/characters/IsoGameCharacter.class");
        byte[] tr = ZombieRewrites.renderLast(orig, ClassLoader.getSystemClassLoader());
        assert tr == null || verified(tr) : "tr fails the verifier";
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
        assert tr == null || verified(tr) : "tr fails the verifier";
        assert tr != null && count(tr, "pzbutter/ZombieMemo.paramGet") == 1 : "get(character, supplier) routed";
        assert ZombieRewrites.paramGet(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
        byte[] zom = FastTest.bytes("zombie/characters/IsoZombie.class");
        SelfTest.load("enabled=true\necsLookupFast=false\n");
        assert ZombieRewrites.paramMemo(zom, ClassLoader.getSystemClassLoader()) == null : "needs ecsLookupFast";
        SelfTest.load("enabled=true\necsLookupFast=true\n");
        byte[] z2 = ZombieRewrites.paramMemo(zom, ClassLoader.getSystemClassLoader());
        assert z2 == null || verified(z2) : "z2 fails the verifier";
        assert z2 != null;
        var m = java.lang.classfile.ClassFile.of().parse(z2);
        assert m.fields().stream().filter(f -> f.fieldName().stringValue().startsWith("pzb$param")).count() == 2 : "two fields";
        assert m.methods().stream().anyMatch(x -> x.methodName().equalsString("getStateMachineParams") && x.methodType().equalsString("(Ljava/lang/Class;)Ljava/util/Map;"));
        assert ZombieRewrites.paramMemo(z2, ClassLoader.getSystemClassLoader()) == null : "already there";
        SelfTest.load("enabled=true\n");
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
        assert a2 == null || verified(a2) : "a2 fails the verifier";
        assert a2 != null && count(a2, "pzbutter/ZombieMemo.ragdollChanged") == 2 : "both writers report";
        byte[] gc = FastTest.bytes("zombie/characters/IsoGameCharacter.class");
        byte[] g2 = ZombieRewrites.ragdollGate(gc, ClassLoader.getSystemClassLoader());
        assert g2 == null || verified(g2) : "g2 fails the verifier";
        assert g2 != null && count(g2, "pzbutter/ZombieMemo.ragdollNone") == 3 : "three questions gated";
        assert ZombieRewrites.ragdollWrites(gc, ClassLoader.getSystemClassLoader()) == null && ZombieRewrites.ragdollGate(ap, ClassLoader.getSystemClassLoader()) == null;
    }

    private static java.util.HashMap<String, Integer> bones() {
        java.util.HashMap<String, Integer> m = new java.util.HashMap<>();
        for (int i = 0; i < 12; i++) m.put("Bone" + i, i * 3);
        return m;
    }

    static void boneMemoIdentityThenEquals() {
        var b = new ZombieMemo.Bone(); var m = bones();
        String lit = "Bone2";
        assert b.index(m, lit, -1) == 6 && b.index(m, lit, -1) == 6 : "identity hit";
        assert b.index(m, new String("Bone2"), -1) == 6 : "equals hit";
    }

    static void boneMemoMissNotStored() {
        var b = new ZombieMemo.Bone(); var m = bones();
        assert b.index(m, "Nope", 77) == 77;
        m.put("Nope", 5);   // a later add must be seen: the miss was not stored
        assert b.index(m, "Nope", 77) == 5;
    }

    static void boneMemoFullStillCorrect() {
        var b = new ZombieMemo.Bone(); var m = bones();
        for (int i = 0; i < 12; i++) assert b.index(m, "Bone" + i, -1) == i * 3 : i;
        for (int i = 0; i < 12; i++) assert b.index(m, "Bone" + i, -1) == i * 3 : i;
    }

    static void boneMemoClearsOnSkinningChange() {
        var b = new ZombieMemo.Bone(); var m = bones();
        assert b.index(m, "Bone1", -1) == 3;
        var m2 = new java.util.HashMap<String, Integer>(); m2.put("Bone1", 99);
        assert b.index(m2, "Bone1", -1) == 99 : "another bone map, no stale index";
        assert b.index(new java.util.HashMap<>(), "Bone1", -1) == -1 : "unknown after the change";
    }

    static void boneMemoNullNameStock() {
        var b = new ZombieMemo.Bone();
        assert b.index(null, "Bone1", 4) == 4 && b.index(bones(), null, 4) == 4;
    }

    static void boneRewrite() {
        byte[] ap = FastTest.bytes("zombie/core/skinnedmodel/animation/AnimationPlayer.class");
        byte[] a2 = ZombieRewrites.boneIndex(ap, ClassLoader.getSystemClassLoader());
        assert a2 == null || verified(a2) : "a2 fails the verifier";
        assert a2 != null && java.lang.classfile.ClassFile.of().parse(a2).fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$bone"));
        assert count(a2, "pzbutter/ZombieMemo$Bone.index") == 1 && count(a2, "pzbutter/ZombieMemo.boneMain") == 1;
        assert ZombieRewrites.boneIndex(a2, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
    }

    /** The class-file verifier finds no error in the rewritten class (the JVM would refuse it at load otherwise). */
    static boolean verified(byte[] cls) {
        var errs = FastTransform.classFile(ClassLoader.getSystemClassLoader()).verify(cls);
        if (!errs.isEmpty()) System.out.println("verify: " + errs.get(0).getMessage());
        return errs.isEmpty();
    }

    static void propIdSameAsName() {
        int[] calls = {0};
        java.util.function.IntSupplier by = () -> { calls[0]++; return 41; };
        assert ZombieMemo.propId(5, 1, by) == 41 && ZombieMemo.propId(5, 1, by) == 41 && calls[0] == 1 : "second read from the cache";
        assert ZombieMemo.propId(6, 1, () -> -1) == -1 && ZombieMemo.propId(6, 1, () -> 9) == -1 : "an unknown name (-1) is cached too";
        assert ZombieMemo.propId(300, 1, by) == 41 && ZombieMemo.propId(300, 1, by) == 41 && calls[0] == 3 : "an ordinal past the table is never cached";
    }

    static void propIdGenerationClears() {
        assert ZombieMemo.propId(7, 2, () -> 1) == 1;
        assert ZombieMemo.propId(7, 3, () -> 2) == 2 : "a new generation asks again";
        assert ZombieMemo.propId(7, 3, () -> 3) == 2;
        ZombieMemo.propGen = 0;
    }

    static void propIdRewrite() {
        byte[] orig = FastTest.bytes("zombie/core/properties/PropertyContainer.class");
        byte[] tr = ZombieRewrites.propId(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && verified(tr);
        assert count(tr, "pzbutter/ZombieMemo.propId") == 2 : "get and has";
        assert ZombieRewrites.propId(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void spotRewrite() {
        byte[] orig = FastTest.bytes("zombie/characters/IsoZombie.class");
        byte[] tr = ZombieRewrites.spotFast(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && verified(tr) : "spottedNew rewrite";
        assert count(tr, "zombie/characters/IsoZombie.isVehicleBetween") == count(orig, "zombie/characters/IsoZombie.isVehicleBetween") : "the stock chain keeps its vehicle test";
        assert count(tr, "zombie/iso/IsoUtils.DistanceManhatten") == count(orig, "zombie/iso/IsoUtils.DistanceManhatten") + 2 : "one copy of the nearer-target test";
        assert count(tr, "random/Rand.Next") == count(orig, "random/Rand.Next") : "no draw added";
        assert ZombieRewrites.spotFast(FastTest.bytes("zombie/characters/IsoGameCharacter.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void statsFoldBitwiseEqual() {
        java.util.Random r = new java.util.Random(7);
        float stock = 1234.5f;
        ZombieMemo.Fold f = new ZombieMemo.Fold();
        f.begin();
        float first = r.nextFloat() * 0.5f;
        stock += first;
        f.start(1, stock, "st");
        for (int i = 0; i < 2000; i++) {
            float a = r.nextFloat() * 0.5f;
            stock += a;
            assert f.add(1, a);
        }
        assert Float.floatToIntBits(f.acc[1]) == Float.floatToIntBits(stock) : "same float adds in the same order";
        assert f.extra[1] == 2000;
    }

    static void statsAddOutsideLoopFalse() {
        ZombieMemo.Fold f = new ZombieMemo.Fold();
        assert !f.add(0, 1f) : "never opened";
        f.begin();
        assert !f.add(0, 1f) : "not started yet: the first zombie of a statistic runs stock";
        f.start(0, 5f, null);
        assert f.add(0, 1f);
        f.end();
        assert !f.add(0, 1f) : "closed";
    }

    static void statsUnknownNameFalse() {
        assert ZombieMemo.statWhich("Zombie's Distance Walked") == 0 && ZombieMemo.statWhich("Zombie's Distance Ran") == 1
            && ZombieMemo.statWhich("Zombie's Distance Crawled") == 2;
        assert ZombieMemo.statWhich("Something else") == -1 && ZombieMemo.statWhich(null) == -1;
        ZombieMemo.Fold f = new ZombieMemo.Fold();
        f.begin();
        assert !f.add(-1, 1f);
    }

    static void statsRewrite() {
        byte[] orig = FastTest.bytes("zombie/characters/IsoZombie.class");
        byte[] tr = ZombieRewrites.statsFold(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && verified(tr);
        assert count(tr, "pzbutter/ZombiePatches.statsInc") == 1 && count(tr, "zombie/statistics/StatisticsManager.incrementStatistic") == 0;
        assert ZombieRewrites.statsFold(FastTest.bytes("zombie/characters/IsoGameCharacter.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void satEmptyWindow() {
        java.util.Random r = new java.util.Random(6);
        ZombieMemo.VehicleGrid g = new ZombieMemo.VehicleGrid();
        g.build();
        assert g.dense() && g.emptyWindow(-9, -9, 9, 9) && g.chunk(0, 0) == null : "no vehicle: empty everywhere";
        for (int run = 0; run < 400; run++) {
            g.clear();
            int ox = r.nextInt(2000) - 1000, oy = r.nextInt(2000) - 1000, n = r.nextInt(40);
            java.util.Map<Long, Object> brute = new java.util.HashMap<>();
            for (int i = 0; i < n; i++) {
                int x = ox + r.nextInt(25), y = oy + r.nextInt(25);
                Object chunk = new Object();
                g.add(x, y, chunk);
                brute.putIfAbsent((long) x << 32 | (y & 0xffffffffL), chunk);   // the first added wins
            }
            g.build();
            assert g.dense();
            for (int q = 0; q < 60; q++) {
                int x0 = ox - 8 + r.nextInt(36), y0 = oy - 8 + r.nextInt(36), x1 = x0 + r.nextInt(8), y1 = y0 + r.nextInt(8);
                boolean empty = true;
                for (int y = y0; y < y1; y++)
                    for (int x = x0; x < x1; x++) {
                        Object want = brute.get((long) x << 32 | (y & 0xffffffffL));
                        assert g.chunk(x, y) == want : "chunk " + x + "," + y;
                        if (want != null) empty = false;
                    }
                assert g.emptyWindow(x0, y0, x1, y1) == empty : "window run " + run;
            }
        }
        g.clear();
        g.add(0, 0, "a");
        g.add(100000, 100000, "b");
        g.build();
        assert !g.dense() && !g.emptyWindow(5, 5, 9, 9) : "far apart: not built, the game is asked";
    }

    static void satWindowMatchesStock() {
        java.util.Random r = new java.util.Random(5);
        for (int i = 0; i < 100000; i++) {
            float p = (r.nextFloat() - 0.3f) * 40000f;
            for (int rad = 4; rad <= 5; rad++) {
                int fl = (int) Math.floor(p);
                assert ZombieMemo.winLo(p, rad) == (fl - rad) / 8 - 1 : "lo " + p;
                assert ZombieMemo.winHi(p, rad) == (int) Math.ceil((double) ((p + rad) / 8.0f)) + 1 : "hi " + p;
            }
        }
    }

    static void nearVehicleRewrite() {
        byte[] orig = FastTest.bytes("zombie/characters/IsoGameCharacter.class");
        byte[] tr = ZombieRewrites.nearVehicle(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && verified(tr);
        assert count(tr, "pzbutter/ZombiePatches.nearVehicleEmpty") == 2 : "both methods";
        assert count(tr, "pzbutter/ZombiePatches.vehicleChunk") == 2 && count(tr, "zombie/iso/IsoCell.getChunk") == 0 : "both loops' lookups";
        assert ZombieRewrites.nearVehicle(tr, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        assert ZombieRewrites.nearVehicle(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    /** Exact segment-vs-oriented-box test (slab method in the box's frame). */
    private static boolean segHitsBox(float cx, float cy, float hx, float hz, double rot, float ax, float ay, float bx, float by) {
        double c = Math.cos(-rot), s = Math.sin(-rot);
        double x0 = (ax - cx) * c - (ay - cy) * s, y0 = (ax - cx) * s + (ay - cy) * c, x1 = (bx - cx) * c - (by - cy) * s, y1 = (bx - cx) * s + (by - cy) * c;
        double lo = 0, hi = 1;
        double[][] slab = {{x0, x1 - x0, hx}, {y0, y1 - y0, hz}};
        for (double[] q : slab) {
            if (Math.abs(q[1]) < 1e-12) { if (Math.abs(q[0]) > q[2]) return false; continue; }
            double t1 = (-q[2] - q[0]) / q[1], t2 = (q[2] - q[0]) / q[1];
            lo = Math.max(lo, Math.min(t1, t2)); hi = Math.min(hi, Math.max(t1, t2));
            if (lo > hi) return false;
        }
        return true;
    }

    static void circleRejectNeverWrong() {
        java.util.Random r = new java.util.Random(11);
        int rejects = 0;
        for (int i = 0; i < 100000; i++) {
            float extX = 1 + r.nextFloat() * 3, extZ = 2 + r.nextFloat() * 6, comX = r.nextFloat() - 0.5f, comZ = r.nextFloat() - 0.5f;
            float hx = extX * 0.5f + comX, hz = extZ * 0.5f + comZ;   // the game's box half sizes (centre-of-mass offset included)
            float rad = ZombieMemo.vehicleRadius(new org.joml.Vector3f(extX, 0, extZ), new org.joml.Vector3f(comX, 0, comZ));
            float cx = r.nextFloat() * 20, cy = r.nextFloat() * 20, ax = r.nextFloat() * 20, ay = r.nextFloat() * 20, bx = r.nextFloat() * 20, by = r.nextFloat() * 20;
            if (ZombieMemo.circleMissesSegment(cx, cy, rad, ax, ay, bx, by)) {
                rejects++;
                assert !segHitsBox(cx, cy, Math.abs(hx), Math.abs(hz), r.nextDouble() * Math.PI * 2, ax, ay, bx, by) : "rejected a segment that hits the box";
            }
        }
        assert rejects > 50000 : "the cull rejects most of a random scene: " + rejects;
        assert !ZombieMemo.circleMissesSegment(5, 5, 1, 0, 0, 10, 10) : "segment through the centre";
        assert ZombieMemo.circleMissesSegment(5, 8, 1, 0, 0, 10, 0) : "segment 8 away";
        assert !ZombieMemo.circleMissesSegment(1, 1, 3, 2, 2, 2, 2) : "zero-length segment inside the circle";
    }

    static void vehicleCullRewrite() {
        byte[] orig = FastTest.bytes("zombie/characters/IsoZombie.class");
        byte[] tr = ZombieRewrites.vehicleCull(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && verified(tr);
        assert count(tr, "pzbutter/ZombiePatches.vehicleMisses") == 1 : "one pre-reject";
        assert count(tr, "zombie/vehicles/BaseVehicle.getIntersectPoint") == count(orig, "zombie/vehicles/BaseVehicle.getIntersectPoint") : "the exact test stays";
        assert ZombieRewrites.vehicleCull(FastTest.bytes("zombie/characters/IsoGameCharacter.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void memoSameAsTree() {
        java.util.TreeMap<String, String> tree = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        tree.put("Base.Shirt", "media/a.xml");
        int[] calls = {0};
        java.util.Map<String, String> counting = new java.util.AbstractMap<>() {
            @Override public String get(Object k) { calls[0]++; return tree.get(k); }
            @Override public java.util.Set<Entry<String, String>> entrySet() { return tree.entrySet(); }
        };
        ZombieMemo.StringMemo m = new ZombieMemo.StringMemo();
        for (String k : new String[] {"Base.Shirt", "base.shirt", "BASE.SHIRT", "Base.Pants", "Base.Shirt", "base.shirt", "Base.Pants"})
            assert java.util.Objects.equals(m.get(counting, k), tree.get(k)) : k;
        assert calls[0] == 4 : "tree asked once per distinct spelling: " + calls[0];
        assert m.get(counting, "Base.Pants") == null && m.get(counting, "Base.Pants") == null : "a miss is remembered as a miss";
    }

    /** devLookupMemoCheck and devRagdollGateCheck: a hit that disagrees with the table, or a true answer with no controller held, is counted. */
    static void devChecks() {
        java.util.TreeMap<String, String> tree = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        tree.put("a", "x");
        ZombieMemo.StringMemo m = new ZombieMemo.StringMemo();
        boolean was = ZombieMemo.lookupCheck;
        ZombieMemo.lookupCheck = true;
        ZombieMemo.lookupBad = ZombieMemo.lookupChecked = 0;
        try {
            assert "x".equals(m.get(tree, "a")) && "x".equals(m.get(tree, "a"));
            assert ZombieMemo.lookupChecked == 1 && ZombieMemo.lookupBad == 0 : "a hit that agrees is checked, not a difference";
            tree.put("a", "y");
            assert "x".equals(m.get(tree, "a")) && ZombieMemo.lookupBad == 1 : "a stale hit is a difference";
        } finally { ZombieMemo.lookupCheck = was; }
        boolean ok = ZombieMemo.ragdollWritesOk;
        ZombieMemo.ragdollWritesOk = true;
        ZombieMemo.ragdollBad = ZombieMemo.ragdollChecked = 0;
        try {
            ZombieMemo.RAGDOLL_LIVE.set(0);
            ZombieMemo.ragdollVerify(0);
            assert ZombieMemo.ragdollBad == 0 : "false with no controller agrees";
            ZombieMemo.ragdollVerify(1);
            assert ZombieMemo.ragdollBad == 1 && ZombieMemo.ragdollChecked == 2 : "true with no controller is a difference";
        } finally { ZombieMemo.ragdollWritesOk = ok; }
    }

    static void memoClearAndNull() {
        java.util.TreeMap<String, String> tree = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        ZombieMemo.StringMemo m = new ZombieMemo.StringMemo();
        assert m.get(tree, "a") == null;
        tree.put("a", "x");
        assert m.get(tree, "a") == null : "memoised miss until cleared";
        m.clear();
        assert "x".equals(m.get(tree, "a"));
        boolean npe = false;
        try { m.get(tree, null); } catch (NullPointerException e) { npe = true; }
        assert npe : "a null key goes to the tree, which throws as stock does";
        ZombieMemo.Guid g = new ZombieMemo.Guid();
        assert "x".equals(g.toPath(tree, "A")) && g.toGuid(tree, "zz") == null;
        assert ZombieMemo.handleGet(null) == null && ZombieMemo.handleGet("nope") == null;
        Object h = new Object();
        ZombieMemo.handleStore(h, "pzb-test-var");
        ZombieMemo.handleStore(new Object(), "pzb-test-var");
        assert ZombieMemo.handleGet("pzb-test-var") == h : "first handle wins; the pool never replaces one";
        ZombieMemo.handleStore(null, "pzb-test-null");
        assert ZombieMemo.handleGet("pzb-test-null") == null;
    }

    static void lookupRewrites() {
        byte[] g = FastTest.bytes("zombie/FileGuidTable.class");
        byte[] tr = ZombieRewrites.guidMemo(g, ClassLoader.getSystemClassLoader());
        assert tr != null && verified(tr);
        assert count(tr, "pzbutter/ZombieMemo$Guid.toPath") == 1 && count(tr, "pzbutter/ZombieMemo$Guid.toGuid") == 1 : "both getters";
        assert ZombieRewrites.guidMemo(tr, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        byte[] p = FastTest.bytes("zombie/core/skinnedmodel/advancedanimation/AnimationVariableHandlePool.class");
        byte[] hp = ZombieRewrites.handleMemo(p, ClassLoader.getSystemClassLoader());
        assert hp != null && verified(hp);
        assert count(hp, "pzbutter/ZombieMemo.handleGet") == 1 && count(hp, "pzbutter/ZombieMemo.handleStore") == 1;
        assert ZombieRewrites.handleMemo(g, ClassLoader.getSystemClassLoader()) == null;
    }

    static void ecsVisitOrderMatchesIterator() {
        for (java.util.Map<Class<?>, Object> map : java.util.List.<java.util.Map<Class<?>, Object>>of(new java.util.HashMap<>(), new java.util.LinkedHashMap<>())) {
            map.put(String.class, "s"); map.put(Integer.class, 7); map.put(StringBuilder.class, new StringBuilder("sb")); map.put(Long.class, 9L);
            java.util.List<Object> stock = new java.util.ArrayList<>(), fast = new java.util.ArrayList<>();
            for (Object o : map.values()) { Object c = zombie_tryCast(o, CharSequence.class); if (c != null) stock.add(c); }
            ZombieMemo.ecsVisit(ZombieMemo.ecsValues(map), CharSequence.class, fast::add);
            assert stock.equals(fast) && stock.size() == 2 : "same callbacks in the same order: " + stock + " vs " + fast;
            java.util.List<Object> two = new java.util.ArrayList<>();
            ZombieMemo.ecsVisit2(ZombieMemo.ecsValues(map), Number.class, (a, p) -> two.add(a + "/" + p), "P");
            assert two.size() == 2 && two.contains("7/P") && two.contains("9/P") : two;
        }
        assert ZombieMemo.ecsValues(null) == null : "no map: stock path (which throws)";
        assert ZombieMemo.ecsValues(new java.util.HashMap<>()).length == 0;
    }

    private static Object zombie_tryCast(Object o, Class<?> c) { return c.isInstance(o) ? c.cast(o) : null; }

    static void ecsRewrites() {
        byte[] e = FastTest.bytes("zombie/characters/ecs/ECSEntity.class");
        byte[] tr = ZombieRewrites.ecsEntity(e, ClassLoader.getSystemClassLoader());
        assert tr != null && verified(tr);
        assert count(tr, "pzbutter/ZombieMemo.ecsVisit") == 1 && count(tr, "pzbutter/ZombieMemo.ecsVisit2") == 1 : "both visit overloads";
        assert count(tr, "pzbutter/ZombieMemo.ecsChanged") == 2 : "after the put and after the remove";
        assert count(tr, "pzbutter/ZombieMemo.ecsCached") == 2 : "one read per visit overload";
        var before = java.lang.classfile.ClassFile.of().parse(e).methods();
        assert java.lang.classfile.ClassFile.of().parse(tr).methods().size() == before.size() : "loaded before premain: no new members";
        assert ZombieMemo.ecsCached(new Object()) == null : "not ours: stock loop";
        ZombieMemo.ecsChanged(new Object());
        assert ZombieRewrites.ecsEntity(tr, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        byte[] o = FastTest.bytes("zombie/iso/IsoObject.class");
        byte[] ot = ZombieRewrites.ecsObject(o, ClassLoader.getSystemClassLoader());
        assert ot != null && verified(ot);
        assert count(ot, "pzbutter/ZombieMemo.ecsValues") == 1;
        assert ZombieRewrites.ecsObject(ot, ClassLoader.getSystemClassLoader()) == null;
        assert ZombieRewrites.ecsObject(e, ClassLoader.getSystemClassLoader()) == null;
    }

    static void surfaceWalkRewrite() {
        byte[] orig = FastTest.bytes("zombie/core/properties/PropertyContainer.class");
        byte[] tr = ZombieRewrites.surfaceWalk(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && verified(tr);
        assert count(orig, "zombie/core/properties/PropertyContainer.forEachEntry") == 1 && count(tr, "zombie/core/properties/PropertyContainer.forEachEntry") == 0
            : "the one forEachEntry call in initSurface is gone";
        assert ZombieRewrites.surfaceWalk(tr, ClassLoader.getSystemClassLoader()) == null : "already rewritten (no lambda call left to replace)";
        assert ZombieRewrites.surfaceWalk(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    /** What a getter answers, or the exception a wrong text in a number property ends in. */
    private static Object answer(Class<?> c, String getter, Object o) throws ReflectiveOperationException {
        try { return c.getMethod(getter).invoke(o); }
        catch (java.lang.reflect.InvocationTargetException e) { return e.getCause().toString(); }
    }

    /** The nine surface values of random tiles are the game's, before and after the properties are numbered anew. */
    static void surfaceWalkSame() throws Exception {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] tr = ZombieRewrites.surfaceWalk(FastTest.bytes("zombie/core/properties/PropertyContainer.class"), cl);
        String name = "zombie.core.properties.PropertyContainer";
        Class<?> ours = new ClassLoader(cl) {
            @Override protected Class<?> loadClass(String n, boolean resolve) throws ClassNotFoundException {
                if (!n.equals(name)) return super.loadClass(n, resolve);
                Class<?> c = findLoadedClass(n);
                return c != null ? c : defineClass(n, tr, 0, tr.length);
            }
        }.loadClass(name), stock = Class.forName(name);
        var map = zombie.core.TilePropertyAliasMap.instance;
        var keptIds = new java.util.HashMap<>(map.propertyToId);
        var kept = new java.util.ArrayList<>(map.properties);
        var register = map.getClass().getDeclaredMethod("register", String.class, java.util.ArrayList.class);
        register.setAccessible(true);
        var r = new java.util.Random(21);
        try {
            for (int numbering = 0; numbering < 4; numbering++) {
                map.properties.clear(); map.propertyToId.clear();
                var names = new java.util.ArrayList<>(SurfaceKeys.NAMES);
                for (int i = 0; i < 60; i++) names.add("Other" + i);
                java.util.Collections.shuffle(names, r);
                for (String n : names) register.invoke(map, n, new java.util.ArrayList<>(java.util.List.of("0", "17", "64", "127", "300", "N", "W", "x")));
                for (int tile = 0; tile < 400; tile++) {
                    Object a = stock.getConstructor().newInstance(), b = ours.getConstructor().newInstance();
                    for (int k = r.nextInt(20); k > 0; k--) {
                        short id = (short) r.nextInt(names.size()), v = (short) r.nextInt(8);
                        for (Object o : new Object[] {a, b}) ((gnu.trove.map.hash.TShortShortHashMap) o).put(id, v);
                    }
                    for (String g : new String[] {"getSurface", "isSurfaceOffset", "isTable", "isTableTop", "getStackReplaceTileOffset", "getItemHeight", "getSlopedSurfaceDirection", "getSlopedSurfaceHeightMin", "getSlopedSurfaceHeightMax"})
                        assert java.util.Objects.equals(answer(stock, g, a), answer(ours, g, b)) : g + " of " + a + " numbering " + numbering;
                }
            }
        } finally {
            map.properties.clear(); map.properties.addAll(kept);
            map.propertyToId.clear(); map.propertyToId.putAll(keptIds);
        }
    }

    /** chunkMapFast (E8): the rewritten getGridSquareDirect answers as the game's own for every square in and around a fixture map. */
    static void gridSquareDirectSame() {
        byte[] orig = FastTest.bytes("zombie/iso/IsoChunkMap.class");
        var cl = ClassLoader.getSystemClassLoader();
        byte[] tr = ZombieRewrites.gridDirect(orig, cl);
        assert tr != null && verified(tr);
        var calls = java.lang.classfile.ClassFile.of().parse(tr).methods().stream().filter(m -> m.methodName().equalsString("getGridSquareDirect"))
            .flatMap(m -> m.code().get().elementList().stream()).filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction).count();
        assert calls == 0 : "no helper left: " + calls;
        assert ZombieRewrites.gridDirect(tr, cl) == null : "already rewritten";
        assert ZombieRewrites.gridDirect(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        try {
            var fast = new ClassLoader(cl) {
                @Override protected Class<?> loadClass(String n, boolean resolve) throws ClassNotFoundException {
                    if (!n.equals("zombie.iso.IsoChunkMap")) return super.loadClass(n, resolve);
                    Class<?> c = findLoadedClass(n);
                    return c != null ? c : defineClass(n, tr, 0, tr.length);
                }
            }.loadClass("zombie.iso.IsoChunkMap");
            var uf = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            uf.setAccessible(true);
            sun.misc.Unsafe u = (sun.misc.Unsafe) uf.get(null);
            final int w = 3, tiles = w * 8;
            var chunks = new zombie.iso.IsoChunk[w * w];
            java.util.Random r = new java.util.Random(3);
            for (int i = 0; i < chunks.length; i++) {
                if (i == 4) continue;                                   // a hole in the map
                var c = (zombie.iso.IsoChunk) u.allocateInstance(zombie.iso.IsoChunk.class);
                c.loaded = i != 7;                                      // one chunk not loaded yet
                c.minLevel = -(i % 3);
                c.maxLevel = i % 4;
                // one level row fewer than the range on one chunk: stock's index guard
                c.squares = new zombie.iso.IsoGridSquare[c.maxLevel - c.minLevel + 1 - (i == 2 ? 1 : 0)][64];
                for (var level : c.squares)
                    for (int k = 0; k < 64; k++)
                        if (r.nextInt(8) != 0) level[k] = (zombie.iso.IsoGridSquare) u.allocateInstance(zombie.iso.IsoGridSquare.class);
                chunks[i] = c;
            }
            Object[] maps = new Object[2];
            java.lang.reflect.Method[] get = new java.lang.reflect.Method[2];
            Class<?>[] types = {zombie.iso.IsoChunkMap.class, fast};
            var savedWidth = new int[2];
            for (int t = 0; t < 2; t++) {
                maps[t] = u.allocateInstance(types[t]);
                for (var e : new String[][] {{"chunkGridWidth", "" + w}, {"chunkWidthInTiles", "" + tiles}}) {
                    var f = types[t].getDeclaredField(e[0]);
                    f.setAccessible(true);
                    if (t == 0) savedWidth[e[0].equals("chunkGridWidth") ? 0 : 1] = f.getInt(null);
                    f.setInt(null, Integer.parseInt(e[1]));
                }
                get[t] = types[t].getMethod("getGridSquareDirect", int.class, int.class, int.class);
            }
            try {
                for (boolean a : new boolean[] {true, false}) {
                    for (int t = 0; t < 2; t++) {
                        for (String n : new String[] {"chunksSwapA", "chunksSwapB"}) {
                            var f = types[t].getDeclaredField(n);
                            f.setAccessible(true);
                            f.set(maps[t], n.endsWith("A") == a ? chunks : new zombie.iso.IsoChunk[w * w]);
                        }
                        var f = types[t].getDeclaredField("readBufferA");
                        f.setAccessible(true);
                        f.setBoolean(maps[t], a);
                    }
                    int found = 0;
                    for (int x = -9; x < tiles + 9; x++)
                        for (int y = -9; y < tiles + 9; y++)
                            for (int z : new int[] {Integer.MIN_VALUE, -33, -32, -3, -2, -1, 0, 1, 2, 3, 4, 31, 32, Integer.MAX_VALUE}) {
                                Object want = get[0].invoke(maps[0], x, y, z), got = get[1].invoke(maps[1], x, y, z);
                                assert want == got : x + "," + y + "," + z + " " + want + " vs " + got;
                                if (want != null) found++;
                            }
                    assert found > 500 : "the fixture reaches squares: " + found;
                }
            } finally {
                int i = 0;
                for (String n : new String[] {"chunkGridWidth", "chunkWidthInTiles"}) {
                    var f = zombie.iso.IsoChunkMap.class.getDeclaredField(n);
                    f.setAccessible(true);
                    f.setInt(null, savedWidth[i++]);
                }
            }
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    static void zExtentsWidthLoopSame() {
        byte[] orig = FastTest.bytes("zombie/iso/IsoChunkMap.class");
        byte[] tr = ZombieRewrites.chunkExtents(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && verified(tr);
        java.util.function.ToLongFunction<byte[]> reads = b -> java.lang.classfile.ClassFile.of().parse(b).methods().stream()
            .filter(mm -> mm.methodName().equalsString("calculateZExtentsForChunkMap")).flatMap(mm -> mm.code().stream()).flatMap(c -> c.elementList().stream())
            .filter(e -> e instanceof java.lang.classfile.instruction.FieldInstruction f && f.name().equalsString("chunksSwapA")).count();
        assert reads.applyAsLong(orig) == 2 && reads.applyAsLong(tr) == 0 : "both bounds now read the width";
        assert ZombieRewrites.chunkExtents(tr, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        assert ZombieRewrites.chunkExtents(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    /** The typed operand equals the game's own print-and-parse (parseValue run by reflection) for booleans and ints; skipped if the class will not load headless. */
    static void typedMatchesParse() {
        assert ZombieMemo.typedOperand(0, true, 5) == null && ZombieMemo.typedOperand(3, true, 5) == null : "float/string/other slots take the stock path";
        assert ZombieMemo.typedOperand(1, true, 0).equals(Boolean.TRUE) && ZombieMemo.typedOperand(1, false, 0).equals(Boolean.FALSE);
        assert ZombieMemo.typedOperand(2, false, -7).equals(7) && ZombieMemo.typedOperand(2, false, 7).equals(7) && ZombieMemo.typedOperand(2, false, 0).equals(0);
        assert ZombieMemo.typedOperand(2, false, Integer.MIN_VALUE).equals(Integer.MIN_VALUE) : "abs(MIN) is MIN, as the parser's overflow gives";
        java.lang.reflect.Method parse;
        try {
            parse = Class.forName("zombie.characters.action.conditions.CharacterVariableCondition").getDeclaredMethod("parseValue", String.class, boolean.class);
            parse.setAccessible(true);
            parse.invoke(null, "1", false);
        } catch (Throwable t) {
            System.out.println("[test] CharacterVariableCondition.parseValue: game class not usable headless, skipped (" + t.getClass().getSimpleName() + ")");
            return;
        }
        try {
            int[] vals = {0, 1, -1, 9, -9, 10, 99, -100, 12345, -98765, 2147483647, -2147483647, Integer.MIN_VALUE};
            for (int v : vals) assert parse.invoke(null, String.valueOf(v), false).equals(ZombieMemo.typedOperand(2, false, v)) : "int " + v;
            java.util.Random r = new java.util.Random(3);
            for (int i = 0; i < 20000; i++) { int v = r.nextInt(); assert parse.invoke(null, Integer.toString(v), false).equals(ZombieMemo.typedOperand(2, false, v)) : "int " + v; }
            assert parse.invoke(null, "true", false).equals(ZombieMemo.typedOperand(1, true, 0)) && parse.invoke(null, "false", false).equals(ZombieMemo.typedOperand(1, false, 0));
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    static void condRewrite() {
        byte[] orig = FastTest.bytes("zombie/characters/action/conditions/CharacterVariableCondition.class");
        byte[] tr = ZombieRewrites.condOperand(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && verified(tr);
        assert count(tr, "pzbutter/ZombiePatches.operand") == 1;
        assert ZombieRewrites.condOperand(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    /** Review fix: the ragdoll gate stays inert unless the AnimationPlayer half (the live count) is installed. */
    static void ragdollGateNeedsWrites() {
        boolean was = ZombieMemo.ragdollWritesOk;
        try {
            ZombieMemo.ragdollWritesOk = false;
            assert !ZombieMemo.ragdollNone() : "no count kept: stock answers";
            ZombieMemo.ragdollWritesOk = true;
            assert ZombieMemo.ragdollNone() == (ZombieMemo.RAGDOLL_LIVE.get() == 0);
            byte[] ap = FastTest.bytes("zombie/core/skinnedmodel/animation/AnimationPlayer.class");
            ZombieMemo.ragdollWritesOk = false;
            assert ZombieRewrites.ragdollWrites(ap, ClassLoader.getSystemClassLoader()) != null && ZombieMemo.ragdollWritesOk : "installing the writes opens the gate";
            assert ZombieRewrites.ragdollWrites(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null : "another class is not this rewrite";
        } finally { ZombieMemo.ragdollWritesOk = was; }
    }

    /** Review fix: a field-adding rewrite is applied again when a class we added to is retransformed; a class loaded before us still fails. */
    static void retransformKeepsAddedMembers() throws Exception {
        java.io.File f = SelfTest.write("enabled=true\necsValuesCache=true\n");
        Settings.load(f);
        try {
            byte[] bytes = FastTest.bytes("zombie/iso/IsoObject.class");
            FastTransform t = new FastTransform();
            byte[] never = t.transform(null, ClassLoader.getSystemClassLoader(), "zombie/iso/IsoObject", Object.class, null, bytes);
            assert never == null : "a class loaded before premain gains no members";
            byte[] first = t.transform(null, ClassLoader.getSystemClassLoader(), "zombie/iso/IsoObject", null, null, bytes);
            assert first != null && count(first, "pzbutter/ZombieMemo.ecsValues") == 1 : "first definition rewritten";
            byte[] again = t.transform(null, ClassLoader.getSystemClassLoader(), "zombie/iso/IsoObject", Object.class, null, bytes);
            assert again != null && count(again, "pzbutter/ZombieMemo.ecsValues") == 1 : "retransform adds the same members again";
            byte[] entity = t.transform(null, ClassLoader.getSystemClassLoader(), "zombie/characters/ecs/ECSEntity", Object.class, null,
                FastTest.bytes("zombie/characters/ecs/ECSEntity.class"));
            assert entity != null && count(entity, "pzbutter/ZombieMemo.ecsVisit") == 1 : "loaded before premain: still rewritten";
        } finally { SelfTest.load("enabled=true\n"); }
    }

    static void sepBlockedPerFrame() {
        int s = ZombieMemo.edgeSlot(1, 2, 0, 1, 3, 0);
        assert s == ZombieMemo.edgeSlot(1, 2, 0, 1, 3, 0) && s >= 0 && s < ZombieMemo.Edges.SIZE : "stable slot in range";
        java.util.Set<Integer> slots = new java.util.HashSet<>();
        for (int x = 0; x < 40; x++) for (int y = 0; y < 40; y++) slots.add(ZombieMemo.edgeSlot(x, y, 0, x + 1, y, 0));
        assert slots.size() > 900 : "1600 neighbouring pairs spread over the table: " + slots.size();
        byte[] orig = FastTest.bytes("zombie/iso/IsoMovingObject.class");
        byte[] tr = ZombieRewrites.separateEdges(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && verified(tr);
        assert count(tr, "pzbutter/ZombiePatches.blockedTo") == 1 && count(tr, "zombie/iso/IsoGridSquare.isBlockedTo") == count(orig, "zombie/iso/IsoGridSquare.isBlockedTo") - 1;
        assert ZombieRewrites.separateEdges(tr, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        assert ZombieRewrites.separateEdges(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    /** separateEdgeBits: the five writer classes get their hooks, and no other class in the jar writes a watched field. */
    static void edgeBitsWritersHooked() {
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        for (String c : EdgeBits.CLASSES) {
            byte[] orig = FastTest.bytes(c + ".class");
            byte[] tr = EdgeBits.rewrite(orig, loader);
            assert tr != null && verified(tr) : c;
            int writes = watchedWrites(orig) + (c.equals(EdgeBits.SQUARE) ? 1 : 0);
            assert count(tr, "pzbutter/EdgeBits.changed") >= writes : c + ": " + count(tr, "pzbutter/EdgeBits.changed") + " hooks for " + writes;
            assert EdgeBits.rewrite(tr, loader) == null : "already rewritten: " + c;
        }
        assert EdgeBits.rewrite(FastTest.bytes("zombie/characters/IsoZombie.class"), loader) == null;
        Thread wasMain = FrameClock.mainThread;
        try {
            FrameClock.mainThread = Thread.currentThread();
            long before = EdgeBits.epoch();
            EdgeBits.changed();
            assert EdgeBits.epoch() == before + 1 : "the game thread's change counts at once";
            FrameClock.mainThread = null;   // as if another thread made the change
            EdgeBits.changed();
            assert EdgeBits.epoch() == before + 2 : "another thread's change is seen by the next frame";
            EdgeBits.changed();
            assert EdgeBits.epoch() == before + 2 : "at most one step a frame for the other threads";
        } finally { FrameClock.mainThread = wasMain; }
        var url = loader.getResource("zombie/iso/IsoGridSquare.class").toString();
        String jar = java.net.URLDecoder.decode(url.substring("jar:file:".length(), url.indexOf('!')), java.nio.charset.StandardCharsets.UTF_8);
        try (var zip = new java.util.zip.ZipFile(jar)) {
            for (var e : java.util.Collections.list(zip.entries())) {
                String n = e.getName();
                if (!n.startsWith("zombie/") || !n.endsWith(".class")) continue;
                if (watchedWrites(zip.getInputStream(e).readAllBytes()) > 0)
                    assert EdgeBits.CLASSES.contains(n.substring(0, n.length() - 6)) : "a writer with no hooks: " + n;
            }
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    private static int watchedWrites(byte[] cls) {
        int n = 0;
        for (var mm : java.lang.classfile.ClassFile.of().parse(cls).methods())
            if (mm.code().isPresent())
                for (var e : mm.code().get())
                    if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.PUTFIELD
                            && EdgeBits.FIELDS.getOrDefault(f.owner().asInternalName(), java.util.Set.of()).contains(f.name().stringValue())) n++;
        return n;
    }
}
