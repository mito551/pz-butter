package pzbutter;

/** Plan 4 sound checks (Task 1: soundTickHz, emitterIdleSkip). Run from SelfTest.main; failures are AssertionErrors. */
final class SoundTest {
    private SoundTest() {}

    static void run() throws Exception {
        gateOpensAtSixtyHz();
        gateNeverSkipsAtSixtyFps();
        gateOffIsAlwaysOpen();
        idleSkipNeverSkipsQueuedSound();
        idleSkipOnlyZombies();
        soundKeysOffByDefault();
        cleanupSweepsBeforeRelease();
        cleanupCompactionIsStock();
        SoundPatches.cleanupGuard.on = true;
        cleanupRingIsStock();
        SoundPatches.cleanupGuard.on = false;
        cleanupRingRewrite();
        hearingBoundNeverDropsAWinner();
        hearingAttenuationMatchesStockConstants();
        hearingAttenuationExactValues();
        fishMemoOncePerMinute();
        fishUpdateGate();
        fishRewriteGatesUpdate();
        fishRewrite();
        try { fishWalkIsStock(); } catch (RuntimeException | Error e) { throw e; } catch (Throwable t) { throw new AssertionError(t); }
        addSoundClampBounds();
        addSoundClampRewrite();
        zoneCacheHitsOnSameSquare();
        zoneCacheDoesNotHoldListener();
        levelRangeOverLoadedChunks();
        fliesDeferSameSquareIsNoToggle();
        fliesDeferClearsOldSquare();
        nullHandleOnlyInsideAddSound();
        limiterFindsLibraryOnPath();
        limiterCeilingClamped();
        limiterAttachesOnceWhenFmodIsUp();
        stereoFoldOnByDefault();
        forceParamsOnlyForStartingSound();
        skipTickHonoursForce();
        gateOpensAfterClockStepsBack();
        skipTickOffWhenFrameClockOff();
        fliesPendingClearRunsWhenGuardOff();
        revisionGateCoversSimBodies();
    }

    /** B-D5-2: the revision gate must name every sim-side body-replacement key exactly — one typo would silently un-gate a body. */
    static void revisionGateCoversSimBodies() {
        assert Keys.REVISION_GATED.equals(java.util.Set.of(
                "loaderCpuFixes", "scriptParserFast", "modWatchAsync", "texCompress", "luaSkipEmpty", "uiLuaFast",
                "worldSoundCleanupFast", "hearingHoist", "worldSoundFast",
                "cutawayInvalidateChanged", "cutawayVisitPrefilter", "cutawayRadius", "cutawayFast",
                "edgeTestFast")) : Keys.REVISION_GATED;
    }

    static void forceParamsOnlyForStartingSound() {
        boolean[] b = {false, true};
        for (boolean tick : b) for (boolean zombie : b) for (boolean starting : b)
            assert SoundTick.forceParams(tick, zombie, starting) == (tick && zombie && starting) : tick + " " + zombie + " " + starting;
    }

    static void skipTickHonoursForce() {
        SoundTick.resetForTest(60);
        SoundTick.on = true;
        SoundPatches.tickGuard.on = true;
        FrameClock.on = true;
        FrameClock.frameNo = 7;
        assert SoundTick.gateOpen(6, 1000);
        assert !SoundTick.gateOpen(7, 1001);       // the gate is closed for frame 7
        assert SoundPatches.skipTick();
        SoundTick.forceBegin();
        try { assert !SoundPatches.skipTick(); }   // inside the force window the parameters update for real
        finally { SoundTick.forceEnd(); }
        assert SoundPatches.skipTick();
        SoundTick.on = false;
        SoundPatches.tickGuard.on = false;
        FrameClock.on = false;
    }

    static void gateOpensAfterClockStepsBack() {
        SoundTick.resetForTest(60);
        assert SoundTick.gateOpen(1, 10_000);
        assert SoundTick.gateOpen(2, 5_000);       // the wall clock went back: open, not closed for good
    }

    static void skipTickOffWhenFrameClockOff() {
        SoundTick.resetForTest(60);
        SoundTick.on = true;
        SoundPatches.tickGuard.on = true;
        FrameClock.frameNo = 7;
        assert SoundTick.gateOpen(6, 1000);
        assert !SoundTick.gateOpen(7, 1001);       // closed for frame 7
        FrameClock.on = false;
        assert !SoundPatches.skipTick();           // a stopped frame counter never freezes a closed memo
        FrameClock.on = true;
        assert SoundPatches.skipTick();
        SoundTick.on = false;
        SoundPatches.tickGuard.on = false;
        FrameClock.on = false;
    }

    static void fliesPendingClearRunsWhenGuardOff() {
        SoundFixes.resetForTest();
        SoundPatches.fliesGuard.on = false;
        Object sq = new Object();
        SoundFixes.fliesEnter();
        assert SoundFixes.fliesSet(sq, false);     // a deferred clear is pending
        SoundPatches.onFliesExit();                // runs the clear (the non-square here fails inside, and is caught)
        assert SoundFixes.fliesExit() == null : "a pending clear survived the update's exit";
    }

    static void limiterFindsLibraryOnPath() throws Exception {
        java.nio.file.Path d = java.nio.file.Files.createTempDirectory("pzb-natives");
        java.nio.file.Files.createFile(d.resolve("libfmod.so"));
        assert AudioLimiter.findLibrary("/nope:" + d, "Linux").equals(d.resolve("libfmod.so"));
        assert AudioLimiter.findLibrary("/nope", "Linux") == null;
        java.nio.file.Files.createFile(d.resolve("fmod.dll"));
        assert AudioLimiter.findLibrary(d.toString(), "Windows 11").equals(d.resolve("fmod.dll"));
    }

    static void limiterAttachesOnceWhenFmodIsUp() {
        assert SoundPatches.fmodUp(false, 7L);                      // FMODManager.init ran to its end: the group handle is set
        assert !SoundPatches.fmodUp(false, 0L) && !SoundPatches.fmodUp(true, 7L);   // init not run, or sound disabled
        AudioLimiter.resetForTest();
        assert AudioLimiter.claim() && !AudioLimiter.claim();       // the init call and the hook can both ask; only one wins
    }

    static void limiterCeilingClamped() {
        assert AudioLimiter.ceiling(-2) == -2f && AudioLimiter.ceiling(5) == 0f && AudioLimiter.ceiling(-40) == -12f;
    }

    static void stereoFoldOnByDefault() {
        Settings.load(SelfTest.write("enabled=true\n"));
        assert Settings.flag("audioLimiterStereoFold");
    }

    static void gateOpensAtSixtyHz() {
        SoundTick.resetForTest(60);                 // interval 1000/60 - 1 = 15 ms
        assert SoundTick.gateOpen(1, 1000);         // first frame opens
        assert SoundTick.gateOpen(1, 1001);         // same frame, same answer
        assert !SoundTick.gateOpen(2, 1008);        // 8 ms later: closed
        assert SoundTick.gateOpen(3, 1016);         // 16 ms after the last opening
        assert SoundTick.gateOpen(3, 1040);         // same frame keeps its first answer (open)
    }

    static void gateNeverSkipsAtSixtyFps() {
        SoundTick.resetForTest(60);
        for (int f = 0; f < 600; f++) assert SoundTick.gateOpen(f, f * 1000L / 60) : f;   // 16-17 ms frames
    }

    static void gateOffIsAlwaysOpen() {
        SoundTick.resetForTest(0);
        assert SoundTick.gateOpen(1, 0) && SoundTick.gateOpen(2, 1);
    }

    /** Plan 33 H4 beat: silent zombies are positioned at sound start, and only once that hook is known to run. */
    static void lazyPosition() {
        boolean lazy = SoundTick.lazy, seen = SoundTick.playHookSeen;
        try {
            SoundTick.lazy = false; SoundTick.playHookSeen = true;
            assert SoundTick.positionSkipped();                        // off: every skipped zombie is positioned
            SoundTick.lazy = true; SoundTick.playHookSeen = false;
            assert SoundTick.positionSkipped();                        // on, but no sound has gone through the hook yet
            SoundTick.playHookSeen = true;
            assert !SoundTick.positionSkipped();
        } finally { SoundTick.lazy = lazy; SoundTick.playHookSeen = seen; }
        // every method of the character emitter that starts a sound has a holder
        java.util.Set<String> held = new java.util.TreeSet<>(), starts = new java.util.TreeSet<>();
        for (Class<?> c : SoundPatches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (p != null && p.className().equals("zombie.characters.CharacterSoundEmitter")) held.add(p.methodName());
        }
        for (java.lang.reflect.Method m : zombie.characters.CharacterSoundEmitter.class.getDeclaredMethods())
            if (m.getName().startsWith("play")) starts.add(m.getName());
        assert held.equals(starts) : held + " " + starts;
    }

    static void idleSkipNeverSkipsQueuedSound() {
        lazyPosition();
        assert SoundTick.skipEmitter(true, true);
        assert !SoundTick.skipEmitter(true, false);   // a queued or playing sound: full path, parameters fresh before tick
    }

    static void idleSkipOnlyZombies() {
        assert !SoundTick.skipEmitter(false, true);   // players, animals
    }

    static void soundKeysOffByDefault() {
        Settings.load(SelfTest.write("enabled=true\n"));
        for (String k : new String[] {"emitterIdleSkip", "worldSoundCleanupFast", "hearingHoist", "worldSoundFast", "soundZoneCache",
                                      "electricityLevelRange", "fliesToggleFix", "fmodNullHandleFix", "corpseFliesCap", "audioLimiter"})
            assert !Settings.flag(k) : k;
        assert Settings.num("soundTickHz") == 0;
    }

    static void cleanupSweepsBeforeRelease() {
        WorldSounds.resetForTest();
        assert !WorldSounds.needsChunkSweep();
        WorldSounds.afterCountdown(true);            // frame N: a sound reached life 0
        assert WorldSounds.needsChunkSweep();        // frame N+1 sweeps chunks before its countdown releases it
        WorldSounds.afterCountdown(false);
        assert !WorldSounds.needsChunkSweep();
    }

    /** The one-pass compaction leaves what the game's remove loop leaves: the live sounds, in their order. */
    static void cleanupCompactionIsStock() {
        java.util.Random r = new java.util.Random(55);
        for (int run = 0; run < 2000; run++) {
            java.util.ArrayList<zombie.WorldSoundManager.WorldSound> list = new java.util.ArrayList<>();
            for (int n = r.nextInt(12); n > 0; n--) {
                zombie.WorldSoundManager.WorldSound w = null;
                if (r.nextInt(8) != 0) {
                    w = new zombie.WorldSoundManager.WorldSound();
                    w.life = r.nextInt(4) - 1;
                }
                list.add(w);
            }
            java.util.List<zombie.WorldSoundManager.WorldSound> want = list.stream().filter(w -> w != null && w.life > 0).toList();
            java.util.ArrayList<zombie.WorldSoundManager.WorldSound> got = new java.util.ArrayList<>(list);
            WorldSounds.dropDead(got);
            assert got.size() == want.size() : run;
            for (int i = 0; i < got.size(); i++) assert got.get(i) == want.get(i) : run;
        }
    }

    /**
     * Random sounds into random chunk lists over many updates: after each update's sweep, the ring has left every list exactly as
     * a stock sweep of all lists would (the model: same countdown, remove everything dead).
     */
    static void cleanupRingIsStock() {
        WorldSounds.resetForTest();
        java.util.Random r = new java.util.Random(17);
        java.util.List<java.util.ArrayList<zombie.WorldSoundManager.WorldSound>> chunks = new java.util.ArrayList<>(), model = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) { chunks.add(new java.util.ArrayList<>()); model.add(new java.util.ArrayList<>()); }
        java.util.List<zombie.WorldSoundManager.WorldSound> live = new java.util.ArrayList<>();
        int removed = 0;
        for (int update = 0; update < 3000; update++) {
            for (int k = r.nextInt(10) < 7 ? 0 : 1 + r.nextInt(4); k > 0; k--) {
                zombie.WorldSoundManager.WorldSound w = new zombie.WorldSoundManager.WorldSound();
                w.life = WorldSounds.LIFE;
                live.add(w);
                for (int c = r.nextInt(3); c >= 0; c--) {
                    int at = r.nextInt(chunks.size());
                    assert WorldSounds.chunkAdd(chunks.get(at), w);
                    model.get(at).add(w);
                }
            }
            WorldSounds.expireDue(true);
            for (var list : model) { int before = list.size(); list.removeIf(w -> w.life <= 0); removed += before - list.size(); }
            assert chunks.equals(model) : "update " + update;
            for (var w : live) w.life--;
            live.removeIf(w -> w.life < 0);
            WorldSounds.tick();
        }
        assert removed > 1000 && !WorldSounds.uneven : removed;
        zombie.WorldSoundManager.WorldSound odd = new zombie.WorldSoundManager.WorldSound();
        odd.life = 5;
        WorldSounds.chunkAdd(chunks.get(0), odd);
        assert WorldSounds.uneven : "another life: back to the full sweep";
        WorldSounds.resetForTest();
    }

    static void cleanupRingRewrite() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = WorldSounds.rewrite(FastTest.bytes("zombie/WorldSoundManager.class"), l);
        assert out != null && FastTransform.verifyError(out, l) == null : "rewritten and verifies";
        assert WorldSounds.rewrite(out, l) == null : "no stock insert left";
        assert WorldSounds.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null;
    }

    /** Whatever cannotBeat rules out would not have replaced the best: any attenuation the game can give, any volume. */
    static void hearingBoundNeverDropsAWinner() {
        java.util.Random r = new java.util.Random(6);
        int pruned = 0;
        for (int i = 0; i < 500_000; i++) {
            int volume = r.nextInt(8) == 0 ? -r.nextInt(500) : r.nextInt(r.nextBoolean() ? 10 : 40_000_000);
            float best = r.nextInt(4) == 0 ? -1000000f : r.nextInt(4) == 0 ? (float) volume : (r.nextFloat() - 0.1f) * 600f;
            float att = r.nextInt(6) == 0 ? 1f : Math.max(Float.MIN_VALUE, r.nextFloat());
            if (WorldSounds.cannotBeat(volume, best)) {
                pruned++;
                assert !((float) volume * att > best) : volume + " " + att + " " + best;
            }
        }
        assert pruned > 1000 : pruned;
    }

    static void hearingAttenuationMatchesStockConstants() {
        // same room, both indoors: plain distance falloff; z counts three times
        float a = WorldSounds.attenuation(10, 0, 0, 0, 0, 1, 50f, true, true, false);
        float b = WorldSounds.attenuation(10, 0, 0, 0, 0, 0, 50f, true, true, false);
        assert a < b;
        float sameRoom = WorldSounds.attenuation(10, 0, 0, 0, 0, 0, 50f, true, true, false);
        float otherRoom = WorldSounds.attenuation(10, 0, 0, 0, 0, 0, 50f, true, false, false);
        float oneOutdoors = WorldSounds.attenuation(10, 0, 0, 0, 0, 0, 50f, true, false, true);
        assert otherRoom < sameRoom && oneOutdoors < otherRoom;
    }

    static void hearingAttenuationExactValues() {
        // hand-computed from stock: ratio = 100 / 50^2 = 0.04; other room x1.2; one outdoors x1.2 x1.4
        assert Math.abs(WorldSounds.attenuation(10, 0, 0, 0, 0, 0, 50f, true, true, false) - 0.96f) < 1e-4f;
        assert Math.abs(WorldSounds.attenuation(10, 0, 0, 0, 0, 0, 50f, true, false, true) - 0.9328f) < 1e-4f;
    }

    /** updateFishingData's minute gate: one run per game minute, again when the minute moves (either way). */
    static void fishUpdateGate() {
        assert FishNoise.newMinute(1000);
        assert !FishNoise.newMinute(1000);
        assert FishNoise.newMinute(1001);
        assert FishNoise.newMinute(1000) : "a clock set back runs again";
        assert FishNoise.newMinute(Long.MIN_VALUE + 1);
    }

    /** The rewritten class opens updateFishingData with the gate call and still verifies. */
    static void fishRewriteGatesUpdate() throws Exception {
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(FishNoise.OWNER + ".class")) { in = s.readAllBytes(); }
        byte[] out = FishNoise.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null;
        var cm = java.lang.classfile.ClassFile.of().parse(out);
        var up = cm.methods().stream().filter(x -> x.methodName().equalsString("updateFishingData")).findFirst().get();
        var els = up.code().get().elementList().stream().filter(e -> e instanceof java.lang.classfile.Instruction).toList();
        assert els.get(0) instanceof java.lang.classfile.instruction.LoadInstruction;
        assert els.get(1) instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("due");
        assert java.lang.classfile.ClassFile.of().verify(out).isEmpty() : java.lang.classfile.ClassFile.of().verify(out);
    }

    static void fishMemoOncePerMinute() {
        FishNoise.changed();
        assert !FishNoise.seen(100, 200, 16, 5);
        assert FishNoise.seen(100, 200, 16, 5);
        assert !FishNoise.seen(100, 200, 16, 6);
        assert !FishNoise.seen(101, 200, 16, 6);
        FishNoise.changed();
        assert !FishNoise.seen(101, 200, 16, 6) : "forgotten after a change";
        for (int i = 0; i < FishNoise.MEMO; i++) assert !FishNoise.seen(i, 0, 1, 6);
        assert !FishNoise.seen(101, 200, 16, 6) : "only the last eight are kept";
        FishNoise.changed();
    }

    /** The new walk leaves the disabled-point map exactly as the game's addSoundNoise does, over random zones, seeds and chum. */
    @SuppressWarnings("unchecked")
    static void fishWalkIsStock() throws Throwable {
        var m = zombie.iso.FishSchoolManager.getInstance();
        java.lang.reflect.Field zf = field("noFishZones"), sf = field("seed"), cf = field("chumPoints"), df = field("noiseFishPointDisabler");
        java.util.ArrayList<int[]> zones = (java.util.ArrayList<int[]>) zf.get(m);
        var chum = (gnu.trove.map.hash.TLongObjectHashMap<Object>) cf.get(null);
        var disabled = (gnu.trove.map.hash.TLongIntHashMap) df.get(null);
        java.lang.reflect.Method hash = zombie.iso.FishSchoolManager.class.getDeclaredMethod("coordsToHash", int.class, int.class);
        hash.setAccessible(true);
        java.util.List<int[]> zonesBefore = new java.util.ArrayList<>(zones);
        int seedBefore = sf.getInt(m);
        java.util.Random r = new java.util.Random(77);
        int hits = 0;
        try {
            for (int run = 0; run < 150; run++) {
                zones.clear();
                int x = 9000 + r.nextInt(500), y = 9000 + r.nextInt(500), radius = run % 10 == 0 ? -r.nextInt(3) : r.nextInt(70);
                for (int i = 1 + r.nextInt(5); i > 0; i--) {
                    int zx = x - 90 + r.nextInt(180), zy = y - 90 + r.nextInt(180);
                    zones.add(new int[] {zx, zy, zx + r.nextInt(60), zy + r.nextInt(60)});
                }
                sf.setInt(m, r.nextInt(100000));
                chum.clear();
                for (int i = r.nextInt(3) == 0 ? r.nextInt(40) : 0; i > 0; i--)
                    chum.put((long) hash.invoke(m, x - 40 + r.nextInt(80), y - 40 + r.nextInt(80)), null);
                disabled.clear();
                m.addSoundNoise(x, y, radius);
                var want = new gnu.trove.map.hash.TLongIntHashMap(disabled);
                disabled.clear();
                FishNoise.changed();
                assert FishNoise.walk(m, x, y, radius);
                assert disabled.equals(want) : "run " + run + ": " + disabled.size() + " against " + want.size();
                hits += want.size();
            }
            assert hits > 500 : "the layouts hit fish: " + hits;
            assert !FishNoise.walk(m, 0, 0, FishNoise.MAX_RADIUS + 1) : "very large radii are the game's";
        } finally {
            zones.clear();
            zones.addAll(zonesBefore);
            sf.setInt(m, seedBefore);
            chum.clear();
            disabled.clear();
            FishNoise.changed();
        }
    }

    private static java.lang.reflect.Field field(String name) throws ReflectiveOperationException {
        var f = zombie.iso.FishSchoolManager.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    static void fishRewrite() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = FishNoise.rewrite(FastTest.bytes(FishNoise.OWNER + ".class"), l);
        assert out != null && FastTransform.verifyError(out, l) == null : "rewritten and verifies";
        assert FishNoise.rewrite(out, l) == null : "twice";
        assert FishNoise.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null;
    }

    static void zoneCacheHitsOnSameSquare() {
        SoundFixes.resetForTest();
        Object p = new Object(), l = new Object();
        assert SoundFixes.zoneCached(p, l, 10, 20, 0) == null;
        SoundFixes.zoneStore(p, l, 10, 20, 0, 7f);
        assert SoundFixes.zoneCached(p, l, 10, 20, 0) == 7f;
        assert SoundFixes.zoneCached(p, l, 11, 20, 0) == null;          // listener moved a square
        assert SoundFixes.zoneCached(p, new Object(), 10, 20, 0) == null; // another listener
        assert SoundFixes.zoneCached(p, l, 10, 20, 1) == null;          // a zone was added or removed
    }

    static void zoneCacheDoesNotHoldListener() {
        SoundFixes.resetForTest();
        Object p = new Object();
        Object l = new Object();
        SoundFixes.zoneStore(p, l, 10, 20, 0, 7f);
        java.lang.ref.WeakReference<Object> ref = new java.lang.ref.WeakReference<>(l);
        l = null;
        long end = System.currentTimeMillis() + 2000;
        while (ref.get() != null && System.currentTimeMillis() < end) {
            System.gc();
            try { Thread.sleep(20); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
        }
        assert ref.get() == null : "the zone cache keeps the listener alive";
        assert p != null;   // the parameter key is still in use here
    }

    static void levelRangeOverLoadedChunks() {
        int[] r = SoundFixes.levelRange(new int[] {0, -1, 0}, new int[] {2, 0, 5});
        assert r[0] == -1 && r[1] == 5;
        assert SoundFixes.levelRange(new int[0], new int[0]) == null;      // nothing loaded: nothing to scan
    }

    static void fliesDeferSameSquareIsNoToggle() {
        SoundFixes.resetForTest();
        Object sq = new Object();
        SoundFixes.fliesEnter();
        assert SoundFixes.fliesSet(sq, false);     // the clear is deferred
        SoundFixes.fliesSet(sq, true);             // the set runs (stock no-op: the value is still true)
        assert SoundFixes.fliesExit() == null;     // same square: nothing to clear
    }

    static void fliesDeferClearsOldSquare() {
        SoundFixes.resetForTest();
        Object oldSq = new Object(), newSq = new Object();
        SoundFixes.fliesEnter();
        assert SoundFixes.fliesSet(oldSq, false);
        SoundFixes.fliesSet(newSq, true);
        assert SoundFixes.fliesExit() == oldSq;    // cleared for real, once
        assert SoundFixes.fliesExit() == null;
    }

    static void nullHandleOnlyInsideAddSound() {
        assert SoundFixes.nullHandle(0, 1) == -1;
        assert SoundFixes.nullHandle(0, 0) == 0;   // Helicopter and others: stock
        assert SoundFixes.nullHandle(12345, 1) == 12345 && SoundFixes.nullHandle(-3, 1) == -3;
    }

    /** worldSoundFast's addSound clamp: lower bounds rise to the maps' first chunk, end bounds fall to their end; no map empties the loop. */
    static void addSoundClampBounds() {
        assert WorldSounds.bound(-75, true, 10, 29) == 10 && WorldSounds.bound(76, false, 10, 29) == 29;
        assert WorldSounds.bound(12, true, 10, 29) == 12 && WorldSounds.bound(20, false, 10, 29) == 20 : "a window inside the maps stays";
        int lo = WorldSounds.bound(-75, true, Integer.MAX_VALUE, Integer.MIN_VALUE), end = WorldSounds.bound(76, false, Integer.MAX_VALUE, Integer.MIN_VALUE);
        assert !(lo < end) : "no map: the loop runs zero times, as stock finds no chunk";
    }

    /** The rewrite finds the loop's four bound locals in the code and clamps them once, before the outer loop starts; it verifies. */
    static void addSoundClampRewrite() {
        byte[] orig = FastTest.bytes(ZombieRewrites.WSM + ".class");
        byte[] tr = ZombieRewrites.soundClamp(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && ZombieMemoTest.verified(tr) : "rewrite fails or does not verify";
        var m = java.lang.classfile.ClassFile.of().parse(tr);
        var calls = m.methods().stream().filter(x -> x.methodName().equalsString("addSound")).flatMap(x -> x.code().get().elementList().stream())
            .filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/WorldSounds"))
            .map(e -> ((java.lang.classfile.instruction.InvokeInstruction) e).name().stringValue()).toList();
        assert calls.equals(java.util.List.of("chunkMinX", "chunkEndX", "chunkMinY", "chunkEndY")) : calls;
        assert ZombieRewrites.soundClamp(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }
}
