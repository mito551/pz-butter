package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;

/** Phase K tests (UpdateBatch, PipeRewrites, the K keys). */
final class PipeTest {
    private PipeTest() {}

    /** Arch Task 13: four threads defer into their own slots at once; every count lands (no shared increment to lose updates). */
    static void deferCountersAreRaceFree() throws Exception {
        final int threads = 4, each = 50_000;
        boolean emitterWas = UpdateBatch.emitterOn;
        UpdateBatch.emitterOn = true;
        UpdateBatch.batching = true;
        UpdateBatch.Slot[] slots = new UpdateBatch.Slot[threads];
        Thread[] ts = new Thread[threads];
        try {
            for (int t = 0; t < threads; t++) {
                UpdateBatch.Slot sl = slots[t] = new UpdateBatch.Slot();
                sl.reset(t);
                ts[t] = new Thread(() -> {
                    UpdateBatch.slot.set(sl);
                    for (int i = 0; i < each; i++) {
                        UpdateBatch.deferBallistics(new Object());
                        UpdateBatch.deferRagdollVehicle(new Object(), new Object(), new Object());
                        UpdateBatch.deferEmitter(new Object());
                    }
                    UpdateBatch.slot.remove();
                });
                ts[t].start();
            }
            for (Thread t : ts) t.join();
        } finally { UpdateBatch.batching = false; UpdateBatch.emitterOn = emitterWas; }
        long b = 0, r = 0, e = 0;
        for (UpdateBatch.Slot sl : slots) { b += sl.ballisticsCount; r += sl.ragdollsCount; e += sl.emittersCount; }
        assert b == (long) threads * each && r == b && e == b : b + " " + r + " " + e;
    }

    static void run() throws Exception {
        modelLockTests();
        updateBatchTests();
        deferCountersAreRaceFree();
        schedTests();
        System.out.println("PipeTest ok");
    }

    // ---- K5 modelLockPerInstance ----

    private static boolean[] initHas(byte[] cf) {   // {has the literal ldc, has new java/lang/Object}
        boolean[] r = new boolean[2];
        for (MethodModel m : ClassFile.of().parse(cf).methods()) {
            if (!m.methodName().equalsString("<init>") || !m.methodType().equalsString("()V")) continue;
            for (CodeElement e : m.code().orElseThrow()) {
                if (e instanceof ConstantInstruction.LoadConstantInstruction c && PipeRewrites.LOCK_LITERAL.equals(c.constantValue())) r[0] = true;
                if (e instanceof NewObjectInstruction n && n.className().asInternalName().equals("java/lang/Object")) r[1] = true;
            }
        }
        return r;
    }

    static void modelLockTests() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] stock = FastTest.bytes(PipeRewrites.MODELINST + ".class");
        boolean[] before = initHas(stock);
        assert before[0] : "stock ModelInstance shares one string literal as the lock";
        byte[] out = PipeRewrites.modelLock(stock, cl);   // locksDistinctPerInstance: the constructor makes a new object per instance
        assert out != null && ZombieMemoTest.verified(out);
        boolean[] after = initHas(out);
        assert !after[0] && after[1] : "the literal is gone from the constructor, a new Object stands in";
        // offSharedLiteral: another class (or an already rewritten one) is not touched, (the default is in the golden files)
        assert PipeRewrites.modelLock(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        assert PipeRewrites.modelLock(out, cl) == null : "no literal left, so nothing to replace";
    }

    // ---- K1 entityUpdateParallel ----

    /** A fake game: objects are int[] {kind, x, id}; kinds 0 inline, 1 batch, 2 remove, 3 skip. */
    static class Fake implements UpdateBatch.Access {
        final java.util.List<String> log = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        final java.util.List<Object[]> fired = new java.util.ArrayList<>();
        float mult = -1;
        final java.util.List<Float> multsSeen = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        int throwOn = -1;
        public int classify(Object o) { return ((int[]) o)[0]; }
        public void step(Object o, Object level) {
            int[] e = (int[]) o;
            multsSeen.add(mult);
            log.add("step " + e[2] + (UpdateBatch.slot.get() != null ? " task" : ""));
            if (e[2] == throwOn) throw new IllegalStateException("boom " + e[2]);
            if (UpdateBatch.capturing()) UpdateBatch.capture(new Object[] {"Ev", e[2]});
            e[1] += 100;   // moves
        }
        public void remove(Object o) { log.add("remove " + ((int[]) o)[2]); }
        public void reused(Object o) { log.add("reused " + ((int[]) o)[2]); }
        public void multiplier(float m) { mult = m; log.add("mult " + m); }
        public void position(Object o, float[] out, int at) { out[at] = ((int[]) o)[1]; out[at + 1] = 0; out[at + 2] = 0; }
        public void fire(Object[] call) { fired.add(call); log.add("fire " + call[1]); }
    }

    static java.util.List<int[]> objs(int... kinds) {
        java.util.List<int[]> l = new java.util.ArrayList<>();
        for (int i = 0; i < kinds.length; i++) l.add(new int[] {kinds[i], i, i});
        return l;
    }

    static void updateBatchTests() throws Exception {
        boolean on = UpdateBatch.guard.on;
        try {
            excludedTypesInline();
            calmFilterWhitelist();
            soundResultIsPerWorker();
            positionSnapshotStable();
            perBucketMultiplier();
            devCheckFlagsBigMoves();
            devTimeCountsTheBatch();
            workerThrowLatches();
            luaEventsReplayedInOrder();
            eventCaptureRewrite();
            groupLockRewrite();
            neverBatchesInMultiplayer();
            lineCheckLockRewrite();
            lazyCacheLockRewrite();
            batchInstallsTheStatsHandOff();
            regionSelectionIsLocked();
            walkingTemporariesArePerWorker();
            walkScratchOnlyOnWorkers();
            instanceScratchFindsTheKnownCases();
            instanceScratchListIsComplete();
            puddleLockRewrite();
            lockRowsApplyAtClassLoad();
            batchNeedsTheLineChecksLocked();
            swallowedThrowLatches();
            soundQueueLockRewrite();
            deferOnlyOnTask();
            drainOrder();
            forcedWithBatch();
            emitterTests();
            batchNeedsEmitterDefer();
            moverBatchesRefusePlayerLosFast();
            pipelineFlight();
            pipelineDevCheck();
            pipelinePomRewrite();
        } finally { UpdateBatch.guard.on = on; UpdateBatch.access = null; UpdateBatch.batching = false; LuaReplay.clear(); }
    }

    static void excludedTypesInline() {
        assert UpdateBatch.excludedType(zombie.characters.IsoPlayer.class);
        assert UpdateBatch.excludedType(zombie.characters.animals.IsoAnimal.class);
        assert UpdateBatch.excludedType(zombie.vehicles.BaseVehicle.class);
        assert UpdateBatch.excludedType(zombie.iso.IsoPhysicsObject.class);
        assert UpdateBatch.excludedType(zombie.iso.objects.IsoDeadBody.class);
        assert !UpdateBatch.excludedType(zombie.characters.IsoZombie.class);
        // in the loop: dead bodies leave through the remove list, reused zombies are skipped, the rest of the inline kinds step at their place
        Fake f = new Fake();
        UpdateBatch.run(objs(0, 2, 3, 0), 4, "L", f);
        assert f.log.equals(java.util.List.of("mult 4.0", "step 0", "remove 1", "reused 2", "step 3", "mult 1.0")) : f.log;
    }

    /** In game (c9, 2026-11-29): RespondToSound on a worker read a null sound. getBiggestSoundZomb answers in one shared static
     * result, which another worker re-initialized; each worker needs its own, in both revisions' lists. */
    static void soundResultIsPerWorker() {
        for (String list : new String[] {"workers-3d39148846.txt", "workers-4a0e9546ec.txt"}) {
            String text;
            try (var in = PipeTest.class.getResourceAsStream("/pzbutter/" + list)) { text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); }
            catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
            assert text.lines().anyMatch(l -> l.startsWith("fresh ") && l.contains(" zombie/WorldSoundManager resultBiggestSound ")) : list + ": the sound result is not per worker";
            assert text.lines().anyMatch("class zombie.WorldSoundManager"::equals) : list + ": WorldSoundManager is not transformed";
        }
    }

    static void calmFilterWhitelist() {
        // in game (c9, 2026-11-29): PathFindState.execute on a worker threw IndexOutOfBounds in PathFindBehavior2.update, 46 times
        assert !UpdateBatch.stateAllowed(zombie.ai.states.PathFindState.instance()) : "path finding stays on the game thread";
        assert UpdateBatch.stateAllowed(zombie.ai.states.ZombieIdleState.instance()) && UpdateBatch.stateAllowed(zombie.ai.states.WalkTowardState.instance());
        // Modern Attack's grab escape runs inside the attack: only while such a mod is there do attackers stay on the game thread
        assert UpdateBatch.stateAllowed(zombie.ai.states.AttackState.instance());
        assert !UpdateBatch.hooksAttack(null) && !UpdateBatch.hooksAttack(java.util.List.of(new ModCompat.Target("zombie.characters.IsoGameCharacter", "Hit", false, "x")));
        assert UpdateBatch.hooksAttack(java.util.List.of(new ModCompat.Target("zombie.characters.IsoGameCharacter", "testDefense", true, "x")));
        UpdateBatch.attackHooked = true;
        try {
            assert !UpdateBatch.stateAllowed(zombie.ai.states.AttackState.instance()) && !UpdateBatch.stateAllowed(zombie.vehicles.AttackVehicleState.instance());
            assert UpdateBatch.stateAllowed(zombie.ai.states.WalkTowardState.instance());
        } finally { UpdateBatch.attackHooked = false; }
        Calm.Facts calm = new Calm.Facts(true, false, false, true, false, false, false, false, false, false, false, false, false, false, false, 20f);
        assert UpdateBatch.calmOk(calm);
        assert !UpdateBatch.calmOk(new Calm.Facts(true, false, false, false, false, false, false, false, false, false, false, false, false, false, false, 20f)) : "a state outside the list";
        assert !UpdateBatch.calmOk(new Calm.Facts(true, false, false, true, false, false, false, false, false, false, false, false, false, false, false, 11.9f)) : "a player within 12";
        assert !UpdateBatch.calmOk(new Calm.Facts(true, false, false, true, true, false, false, false, false, false, false, false, false, false, false, 20f)) : "a target";
        assert !UpdateBatch.calmOk(new Calm.Facts(true, false, false, true, false, false, true, false, false, false, false, false, false, false, false, 20f)) : "burning";
        assert !UpdateBatch.calmOk(new Calm.Facts(true, false, false, true, false, false, false, true, false, false, false, false, false, false, false, 20f)) : "ragdolled";
        // devEntityReasons: the first failing fact names the reason; 0 = calm
        assert Calm.reason(calm) == 0;
        assert Calm.REASONS[Calm.reason(new Calm.Facts(true, false, false, true, true, false, false, false, false, false, false, false, false, false, false, 11f))].equals("target") : "target before player";
        assert Calm.REASONS[Calm.reason(new Calm.Facts(true, false, false, true, false, false, false, false, false, false, false, false, false, false, false, 11.9f))].equals("player12");
        assert Calm.REASONS[Calm.reason(new Calm.Facts(true, false, false, false, false, false, false, false, false, false, false, false, false, false, false, 20f))].equals("state");
        assert Calm.REASONS[Calm.reason(new Calm.Facts(true, false, false, true, false, false, false, false, false, false, false, false, false, false, true, 20f))].equals("attacking");
        assert UpdateBatch.looseOk(false, false, false) && !UpdateBatch.looseOk(true, false, false) && !UpdateBatch.looseOk(false, true, false) && !UpdateBatch.looseOk(false, false, true);
    }

    static void positionSnapshotStable() {
        Fake f = new Fake();
        var l = objs(1, 1, 0);
        UpdateBatch.run(l, 2, null, f);
        assert l.get(0)[1] == 100 && l.get(1)[1] == 101 : "the entities moved in their tasks";
        assert UpdateBatch.snapX(0) == 0 && UpdateBatch.snapX(1) == 1 : "the snapshot holds the positions of the dispatch";
    }

    static void perBucketMultiplier() {
        Fake f = new Fake();
        UpdateBatch.run(objs(0, 1, 1, 0), 8, null, f);
        assert f.multsSeen.stream().allMatch(m -> m == 8.0f) : "every step, inline or on a task, ran under the bucket's multiplier: " + f.multsSeen;
        assert f.mult == 1.0f : "and the multiplier is 1 again after the join";
        assert f.log.get(0).equals("mult 8.0") && f.log.get(f.log.size() - 1).equals("mult 1.0");
    }

    /** devEntityUpdateTime: a timed batch adds to the worker, fork-join and replay totals, and the status line shows them. */
    static void devTimeCountsTheBatch() {
        boolean was = UpdateBatch.timing;
        UpdateBatch.timing = true;
        try {
            UpdateBatch.taskNs.reset();
            UpdateBatch.run(objs(0, 1, 1, 0), 1, null, new Fake());
            assert UpdateBatch.taskNs.sum() > 0 && UpdateBatch.wallNs > 0 : "the batch was timed";
            assert UpdateBatch.status().contains("in the fork-join") : UpdateBatch.status();
        } finally { UpdateBatch.timing = was; }
    }

    /** devEntityUpdateCheck: a step of 100 squares breaks the bound, a step of 1 does not; a zombie queued twice is a violation. */
    static void devCheckFlagsBigMoves() {
        boolean was = UpdateBatch.check;
        UpdateBatch.check = true;
        try {
            UpdateBatch.checkBad = 1000;   // past the log limit: the test stays quiet
            long before = UpdateBatch.checkBad;
            UpdateBatch.run(objs(1, 1, 1), 4, null, new Fake());   // Fake.step moves 100
            assert UpdateBatch.checkBad - before == 3 : "three zombies jumped 100 squares: " + (UpdateBatch.checkBad - before);
            Fake small = new Fake() {
                @Override public void step(Object o, Object level) { ((int[]) o)[1] += 1; }
            };
            before = UpdateBatch.checkBad;
            UpdateBatch.run(objs(1, 1, 1), 4, null, small);
            assert UpdateBatch.checkBad == before : "a one-square step is inside the bound";
            int[] twice = {1, 0, 7};
            before = UpdateBatch.checkBad;
            UpdateBatch.run(java.util.List.of(twice, twice), 4, null, small);
            assert UpdateBatch.checkBad - before == 1 : "the same zombie queued twice is one violation";
        } finally { UpdateBatch.check = was; }
    }

    static void workerThrowLatches() {
        Fake f = new Fake();
        f.throwOn = 2;
        UpdateBatch.guard.on = true;
        UpdateBatch.run(objs(1, 1, 1, 1), 4, null, f);
        assert !UpdateBatch.guard.on : "a task that threw switches the key off";
        assert f.log.stream().filter(x -> x.startsWith("step")).count() == 4 : "the other tasks still ran";
        assert f.mult == 1.0f;
        assert !UpdateBatch.enabled() : "from the next frame the stock loop runs";
        assert !UpdateBatch.onBucket(null, 0);
    }

    static void luaEventsReplayedInOrder() throws Exception {
        LuaGate.resetForTest(); LuaGate.guard.on = true; LuaGate.claim();
        FrameBatch.start(4);
        try {
            UpdateBatch.guard.on = true;
            Fake f = new Fake();
            UpdateBatch.run(objs(1, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1), 4, null, f);
            assert f.fired.size() == 11 : f.fired.size();
            for (int i = 0, id = 0; i < f.fired.size(); i++, id++) {
                if (id == 1) id++;
                assert (int) f.fired.get(i)[1] == id : "queue order, not completion order: " + i + " " + f.fired.get(i)[1];
            }
            int firstFire = f.log.indexOf("fire 0"), lastStep = f.log.lastIndexOf(f.log.stream().filter(x -> x.startsWith("step")).reduce((a, b) -> b).get());
            assert firstFire > lastStep : "events come after every task has ended";
            assert !UpdateBatch.capturing() : "nothing captures outside a batch";
        } finally { FrameBatch.stopForTest(); LuaGate.resetForTest(); }
    }

    static void eventCaptureRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] stock = FastTransform_bytes(PipeRewrites.EVENTS);
        byte[] out = PipeRewrites.eventCapture(stock, cl);
        assert out != null && ZombieMemoTest.verified(out) : "all nine plain triggerEvent overloads rewritten and the class verifies";
        int calls = 0;
        for (MethodModel m : ClassFile.of().parse(out).methods()) {
            if (!m.methodName().equalsString("triggerEvent")) continue;
            boolean hasHook = false;
            for (CodeElement e : m.code().orElseThrow()) if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("capturing")) hasHook = true;
            calls++;
            assert hasHook : m.methodTypeSymbol();
        }
        assert calls == 9 : calls;
        assert PipeRewrites.eventCapture(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void groupLockRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] out = PipeRewrites.groupLock(FastTest.bytes(PipeRewrites.GROUPS + ".class"), cl);
        assert out != null && ZombieMemoTest.verified(out) : "both methods rewritten and the class verifies";
        int sync = 0;
        for (MethodModel m : ClassFile.of().parse(out).methods())
            if ((m.flags().flagsMask() & ClassFile.ACC_SYNCHRONIZED) != 0) sync++;
        assert sync == 2 : sync;
        assert PipeRewrites.groupLock(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        assert PipeRewrites.groupLock(out, cl) != null : "idempotent shape";
    }

    static void neverBatchesInMultiplayer() {
        assert UpdateBatch.gate(true, 4, true, false, false) : "single player";
        assert !UpdateBatch.gate(true, 4, true, true, false) : "server";
        assert !UpdateBatch.gate(true, 4, true, false, true) : "multiplayer client";
        assert !UpdateBatch.gate(false, 4, true, false, false) && !UpdateBatch.gate(true, 1, true, false, false) && !UpdateBatch.gate(true, 4, false, false, false);
    }

    /** 2026-11-28 crash: every caller of lccMain shares its scratch lists and point pool. */
    static void lineCheckLockRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] stock = FastTest.bytes(PipeRewrites.MAP2 + ".class");
        byte[] out = PipeRewrites.lineCheckLock(stock, cl);
        assert out != null && ZombieMemoTest.verified(out) : "rewritten and verifies";
        var sync = new java.util.TreeSet<String>();
        for (MethodModel m : ClassFile.of().parse(out).methods())
            if ((m.flags().flagsMask() & ClassFile.ACC_SYNCHRONIZED) != 0) sync.add(m.methodName().stringValue());
        assert sync.equals(java.util.Set.of("lineClearCollide", "getCollidepoint", "canStandAt", "addRequest", "cancelRequest")) : sync;
        // S2-P2: the same for the native pathfinder's request table
        byte[] nativeOut = PipeRewrites.nativeRequestLock(FastTest.bytes(PipeRewrites.NATIVE + ".class"), cl);
        assert nativeOut != null && ZombieMemoTest.verified(nativeOut) : "native rewritten and verifies";
        var nativeSync = new java.util.TreeSet<String>();
        for (MethodModel m : ClassFile.of().parse(nativeOut).methods())
            if ((m.flags().flagsMask() & ClassFile.ACC_SYNCHRONIZED) != 0) nativeSync.add(m.methodName().stringValue());
        assert nativeSync.containsAll(java.util.Set.of("addRequest", "cancelRequest")) : nativeSync;
        assert PipeRewrites.nativeRequestLock(stock, cl) == null;
        assert PipeRewrites.nativeRequestLock(nativeOut, cl) != null : "idempotent";
        // every method of the game that reads the shared checker is locked, or is the game thread's own debug drawing
        for (MethodModel m : ClassFile.of().parse(out).methods())
            if (m.code().isPresent() && m.code().get().elementList().stream().anyMatch(e -> e instanceof java.lang.classfile.instruction.FieldInstruction f
                    && f.name().equalsString("lccMain") && f.opcode() == java.lang.classfile.Opcode.GETFIELD))
                assert (m.flags().flagsMask() & ClassFile.ACC_SYNCHRONIZED) != 0 || m.methodName().equalsString("render") : "unlocked reader " + m.methodName().stringValue();
        assert PipeRewrites.lineCheckLock(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    /** S2-A: the audit must see what broke on 2026-11-28 (the checker inside PolygonalMap2 and its pool) and S2-P2's request map. */
    static void instanceScratchFindsTheKnownCases() throws Exception {
        var jar = java.nio.file.Path.of(Class.forName("zombie.GameWindow", false, ClassLoader.getSystemClassLoader())
            .getProtectionDomain().getCodeSource().getLocation().toURI());
        String found = String.join("\n", InstanceScratch.run(jar, java.util.List.of(
            "zombie.characters.IsoZombie.preupdate:()V", "zombie.characters.IsoZombie.update:()V", "zombie.characters.ecs.ECSEntity.frameStep:()V")));
        for (String field : new String[] {"PolygonalMap2.lccMain", "LineClearCollideMain.pointPool", "LineClearCollideMain.pts",
                "LineClearCollideMain.perp", "PolygonalMap2.requestMap"})
            assert found.contains("zombie/pathfind/" + field + ":") : field;
    }

    /** S2-A gate: every field the audit lists has a verdict line in the checked-in list (named for the game revision it was made on). */
    static void instanceScratchListIsComplete() throws Exception {
        var jar = java.nio.file.Path.of(Class.forName("zombie.GameWindow", false, ClassLoader.getSystemClassLoader())
            .getProtectionDomain().getCodeSource().getLocation().toURI());
        var verdicts = new java.util.HashMap<String, String>();
        for (String line : java.nio.file.Files.readAllLines(java.nio.file.Path.of("test/pzbutter/instance-scratch-3d39148846.txt"))) {
            if (line.startsWith("#") || line.isBlank()) continue;
            String[] cols = line.split(" \\| ", 3);
            assert cols.length == 3 && java.util.Set.of("read-only", "writer-unreached", "covered", "unseen").contains(cols[1])
                && !cols[2].isBlank() : "no verdict: " + line;
            String[] head = cols[0].split(" ");
            verdicts.put(head[0] + " " + head[1], cols[1]);
        }
        var unlisted = new java.util.ArrayList<String>();
        for (String line : InstanceScratch.run(jar, java.util.List.of(
                "zombie.characters.IsoZombie.preupdate:()V", "zombie.characters.IsoZombie.update:()V", "zombie.characters.ecs.ECSEntity.frameStep:()V"))) {
            String[] head = line.split(" ");
            if (!verdicts.containsKey(head[0] + " " + head[1])) unlisted.add(line);
        }
        assert unlisted.isEmpty() : unlisted.size() + " fields with no verdict:\n" + String.join("\n", unlisted);
        // Passing this does NOT clear the parallel update: it only says every field has a label. 'unseen' means not verified safe.
        long unseen = verdicts.values().stream().filter("unseen"::equals).count();
        if (unseen > 0) assert java.nio.file.Files.readAllLines(java.nio.file.Path.of("test/pzbutter/golden/defaults.properties"))
            .contains("entityUpdateParallel=false") : "entityUpdateParallel may not default on while " + unseen + " fields are unverified";
    }

    /** computePuddle keeps a plain list and six per-square values in statics: two workers must not be inside at once. */
    static void puddleLockRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] out = PipeRewrites.puddleLock(FastTest.bytes(PipeRewrites.PUDDLES + ".class"), cl);
        assert out != null && ZombieMemoTest.verified(out) : "rewritten and verifies";
        var sync = new java.util.TreeSet<String>();
        for (MethodModel m : ClassFile.of().parse(out).methods()) {
            if ((m.flags().flagsMask() & ClassFile.ACC_SYNCHRONIZED) != 0) sync.add(m.methodName().stringValue());
            else assert (m.flags().flagsMask() & ClassFile.ACC_PRIVATE) != 0 || m.methodName().stringValue().startsWith("<") : "another way in: " + m.methodName().stringValue();
        }
        assert sync.equals(java.util.Set.of("computePuddle")) : sync;
        assert PipeRewrites.puddleLock(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        assert UpdateBatch.puddlesLocked(LockedPuddles.class) && !UpdateBatch.puddlesLocked(UnlockedPuddles.class);
    }

    /** entityUpdatePipeline: the combined frame. No pool here, so the flight runs the old way on the game thread, each task under its own multiplier. */
    static void pipelineFlight() {
        Fake f = new Fake();
        Object[] its = {new int[] {1, 0, 0}, new int[] {1, 1, 1}, new int[] {1, 2, 2}};
        float[] pom = {1f, 2f, 4f};
        Object[] inl = {new int[] {0, 0, 10}, new int[] {0, 0, 11}};
        float[] ipom = {2f, 4f};
        UpdateBatch.fly(f, 3, its, new Object[3], pom, 2, inl, new Object[2], ipom);
        assert f.multsSeen.equals(java.util.List.of(1f, 2f, 4f, 2f, 4f)) : "each entity under its own bucket's multiplier: " + f.multsSeen;
        assert f.fired.size() == 3 && f.fired.get(0)[1].equals(0) && f.fired.get(2)[1].equals(2) : "events replay in queue order";
        assert f.mult == 1.0f : "the multiplier is back at 1 after the drain";
        int fireAt = f.log.indexOf("fire 1");
        assert f.log.get(fireAt - 1).equals("mult 2.0") : "an event fires under its slot's multiplier: " + f.log;
        assert !UpdateBatch.batching : "capture is off after the join";
        // a throwing task fails the batch (the key latches off), and the frame still finishes
        boolean on = UpdateBatch.guard.on;
        UpdateBatch.guard.on = true;
        Fake g = new Fake();
        g.throwOn = 1;
        UpdateBatch.fly(g, 3, new Object[] {new int[] {1, 0, 0}, new int[] {1, 1, 1}, new int[] {1, 2, 2}}, new Object[3], pom, 0, new Object[0], new Object[0], new float[0]);
        assert !UpdateBatch.guard.on : "a throwing task latches entityUpdateParallel off";
        UpdateBatch.guard.on = on;
        UpdateBatch.failures = 0;
    }

    /** C-382: devEntityUpdateCheck also checks the zombies flown on the pipeline path, bounded by the largest bucket multiplier. */
    static void pipelineDevCheck() {
        boolean was = UpdateBatch.check;
        UpdateBatch.check = true;
        try {
            UpdateBatch.checkBad = 1000;   // past the log limit: the test stays quiet
            long before = UpdateBatch.checkBad, seen = UpdateBatch.checked;
            UpdateBatch.fly(new Fake(), 2, new Object[] {new int[] {1, 0, 0}, new int[] {1, 1, 1}}, new Object[2], new float[] {1f, 4f},
                0, new Object[0], new Object[0], new float[0]);   // Fake.step moves 100
            assert UpdateBatch.checked - seen == 2 : "both flown zombies are checked: " + (UpdateBatch.checked - seen);
            assert UpdateBatch.checkBad - before == 2 : "two zombies jumped 100 squares: " + (UpdateBatch.checkBad - before);
            Fake small = new Fake() {
                @Override public void step(Object o, Object level) { ((int[]) o)[1] += 3; }
            };
            before = UpdateBatch.checkBad;
            UpdateBatch.fly(small, 2, new Object[] {new int[] {1, 0, 0}, new int[] {1, 1, 1}}, new Object[2], new float[] {4f, 4f},
                0, new Object[0], new Object[0], new float[0]);
            assert UpdateBatch.checkBad == before : "three squares at multiplier 4 is inside the bound";
        } finally { UpdateBatch.check = was; }
    }

    /** The pom rewrite: no read of the shared field is left in the three classes, each calls UpdateBatch.pom, and the classes verify. */
    static void pipelinePomRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        for (String c : new String[] {"zombie/GameTime", "zombie/characters/IsoZombie", "zombie/util/FrameDelay"}) {
            byte[] out = PipeRewrites.pomReads(FastTest.bytes(c + ".class"), cl);
            assert out != null && ZombieMemoTest.verified(out) : c + " rewritten and verifies";
            int[] reads = {0}, calls = {0};
            for (MethodModel m : ClassFile.of().parse(out).methods()) {
                if (m.code().isEmpty()) continue;
                for (var e : m.code().get().elementList()) {
                    if (e instanceof java.lang.classfile.instruction.FieldInstruction fi && fi.opcode() == java.lang.classfile.Opcode.GETFIELD
                            && fi.name().equalsString("perObjectMultiplier")) reads[0]++;
                    if (e instanceof java.lang.classfile.instruction.InvokeInstruction ii && ii.owner().asInternalName().equals("pzbutter/UpdateBatch") && ii.name().equalsString("pom")) calls[0]++;
                }
            }
            assert reads[0] == 0 && calls[0] > 0 : c + " reads " + reads[0] + " calls " + calls[0];
        }
        assert PipeRewrites.pomReads(FastTest.bytes("zombie/GameWindow.class"), cl) == null : "a class without a read is left alone";
        // GameTime's reads are only in the getters: the rewrite is registered, does not add members, and is off by default
        assert Rewrites.ALL.stream().filter(r -> r.key().equals("entityUpdatePipeline")).allMatch(r -> !r.addsFields());
    }

    /** A rewrite that changes method flags cannot be applied to a loaded class: it must be registered as such. */
    static void lockRowsApplyAtClassLoad() {
        var locked = new java.util.TreeSet<String>();
        for (Rewrites.R r : Rewrites.ALL)
            if (java.util.Set.of(PipeRewrites.GROUPS, PipeRewrites.MAP2, PipeRewrites.NATIVE, PipeRewrites.PUDDLES, PipeRewrites.PROPS, PipeRewrites.SQUARE, "zombie/iso/areas/isoregion/data/DataRoot").contains(r.cls())
                    && r.key().equals("entityUpdateParallel")) {
                assert r.addsFields() : r.cls() + " changes method flags but is registered as a retransformable rewrite";
                locked.add(r.cls());
            }
        assert locked.size() == 7 : locked;
    }

    // 8b-2 F-SHARED: DataRoot's three square lookups write one shared selection object and read it back
    static void regionSelectionIsLocked() {
        var cl = ClassLoader.getSystemClassLoader();
        String cls = "zombie/iso/areas/isoregion/data/DataRoot";
        byte[] out = FastTest.bytes(cls + ".class");
        for (Rewrites.R r : Rewrites.ALL)
            if (r.key().equals("entityUpdateParallel") && r.cls().equals(cls)) { assert r.addsFields(); out = r.fn().apply(out, cl); }
        assert out != null && ZombieMemoTest.verified(out);
        int readers = 0;
        for (MethodModel m : ClassFile.of().parse(out).methods())
            if (!m.methodName().equalsString("<init>") && m.code().isPresent() && m.code().get().elementList().stream().anyMatch(e ->
                    e instanceof java.lang.classfile.instruction.FieldInstruction f && f.name().equalsString("selectInternal"))) {
                readers++;
                assert (m.flags().flagsMask() & ClassFile.ACC_SYNCHRONIZED) != 0 : "unlocked user of the shared selection: " + m.methodName().stringValue();
            }
        assert readers == 3 : readers;
    }

    // AI states are one object for every zombie (or keep static vectors): on workers every read of a temporary goes through a call
    // that hands the worker its own copy. WalkTowardState runs on workers by default; the rest with entityUpdateSafeStates=false
    static void walkingTemporariesArePerWorker() {
        var cl = ClassLoader.getSystemClassLoader();
        Object[][] want = {
            {"zombie/ai/states/WalkTowardState", java.util.Set.of("temp", "worldPos"), 16},
            {"zombie/ai/states/LungeState", java.util.Set.of("temp"), 4},
            {"zombie/vehicles/AttackVehicleState", java.util.Set.of("worldPos"), 1},
            {"zombie/ai/states/ZombieOnGroundState", java.util.Set.of("tempVector", "tempVectorBonePos"), 14},
            {"zombie/characters/IsoZombie", java.util.Set.of("tempBodies"), 5}};   // the corpse search of a zombie with no target: calm
        for (Object[] w : want) {
            String cls = (String) w[0];
            var fields = (java.util.Set<?>) w[1];
            byte[] out = FastTest.bytes(cls + ".class");
            for (Rewrites.R r : Rewrites.ALL)
                if (r.key().equals("entityUpdateParallel") && r.cls().equals(cls)) { assert !r.addsFields() : cls; out = r.fn().apply(out, cl); }
            assert out != null && ZombieMemoTest.verified(out) : cls;
            int reads = 0;
            for (MethodModel m : ClassFile.of().parse(out).methods()) {
                if (m.methodName().equalsString("<init>") || m.methodName().equalsString("<clinit>") || m.code().isEmpty()) continue;
                var code = m.code().get().elementList().stream().filter(e -> e instanceof java.lang.classfile.Instruction).toList();
                for (int i = 0; i < code.size(); i++)
                    if (code.get(i) instanceof java.lang.classfile.instruction.FieldInstruction f && f.owner().asInternalName().equals(cls)
                            && (f.opcode() == java.lang.classfile.Opcode.GETFIELD || f.opcode() == java.lang.classfile.Opcode.GETSTATIC)
                            && fields.contains(f.name().stringValue())) {
                        reads++;
                        assert code.get(i + 1) instanceof java.lang.classfile.instruction.InvokeInstruction c && c.owner().asInternalName().equals("pzbutter/WalkScratch")
                            : "a worker would read the shared object in " + cls + "." + m.methodName().stringValue();
                    }
            }
            assert reads == (Integer) w[2] : cls + " " + reads;
        }
    }

    static void walkScratchOnlyOnWorkers() throws Exception {
        var own = new zombie.iso.Vector2();
        var spot = new org.joml.Vector3f();
        assert WalkScratch.temp(own) == own && WalkScratch.worldPos(spot) == spot : "any other thread keeps the state's objects";
        var got = new Object[2][];
        for (int i = 0; i < 2; i++) {
            int n = i;
            Thread w = LuaGate.worker(() -> got[n] = new Object[] {WalkScratch.temp(own), WalkScratch.temp(own), WalkScratch.worldPos(spot)}, "walk-test-" + i);
            w.start();
            w.join();
        }
        assert got[0][0] != own && got[0][0] == got[0][1] && got[0][2] != spot : "a worker has one copy of its own";
        assert got[1][0] != got[0][0] && got[1][2] != got[0][2] : "and not another worker's";
    }

    // UpdateBatch.deferStat is reached only through zombieStatsFold's call swap: without it workers would write the statistics map
    static void batchInstallsTheStatsHandOff() {
        Rewrites.R row = Rewrites.ALL.stream().filter(r -> r.key().equals("zombieStatsFold")).findFirst().orElseThrow();
        try {
            SelfTest.load("enabled=true\nentityUpdateParallel=false\nzombieStatsFold=false\n");
            assert !row.enabled() : "both keys off: stock";
            SelfTest.load("enabled=true\nentityUpdateParallel=true\nzombieStatsFold=false\n");
            assert row.enabled() : "the batch needs the swap with zombieStatsFold off";
        } finally {
            SelfTest.load("enabled=true\n");
        }
    }

    /** 8b-2 F-SHARED: two caches mark themselves ready before their value is stored (initSurface; isFree, shared with isNotBlocked). */
    static void lazyCacheLockRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        String[][] want = {{PipeRewrites.PROPS, "initSurface"}, {PipeRewrites.SQUARE, "isFree", "isNotBlocked"}};
        for (String[] w : want) {
            byte[] stock = FastTest.bytes(w[0] + ".class");
            byte[] out = w[0].equals(PipeRewrites.PROPS) ? PipeRewrites.surfaceCacheLock(stock, cl) : PipeRewrites.freeCacheLock(stock, cl);
            assert out != null && ZombieMemoTest.verified(out) : w[0];
            var added = new java.util.TreeSet<String>();
            var before = new java.util.HashSet<String>();
            for (MethodModel m : ClassFile.of().parse(stock).methods())
                if ((m.flags().flagsMask() & ClassFile.ACC_SYNCHRONIZED) != 0) before.add(m.methodName().stringValue() + m.methodType().stringValue());
            for (MethodModel m : ClassFile.of().parse(out).methods())
                if ((m.flags().flagsMask() & ClassFile.ACC_SYNCHRONIZED) != 0 && !before.contains(m.methodName().stringValue() + m.methodType().stringValue()))
                    added.add(m.methodName().stringValue());
            assert added.equals(new java.util.TreeSet<>(java.util.Arrays.asList(w).subList(1, w.length))) : w[0] + " " + added;
        }
        assert PipeRewrites.surfaceCacheLock(FastTest.bytes(PipeRewrites.SQUARE + ".class"), cl) == null;
        assert PipeRewrites.freeCacheLock(FastTest.bytes(PipeRewrites.PROPS + ".class"), cl) == null;
        // both orders with propertySurfaceNoAlloc, which replaces initSurface's body
        byte[] stock = FastTest.bytes(PipeRewrites.PROPS + ".class");
        for (byte[] chained : new byte[][] {ZombieRewrites.surfaceWalk(PipeRewrites.surfaceCacheLock(stock, cl), cl),
                PipeRewrites.surfaceCacheLock(ZombieRewrites.surfaceWalk(stock, cl), cl)}) {
            assert chained != null && ZombieMemoTest.verified(chained);
            assert ClassFile.of().parse(chained).methods().stream().anyMatch(m -> m.methodName().equalsString("initSurface")
                && (m.flags().flagsMask() & ClassFile.ACC_SYNCHRONIZED) != 0) : "the lock survives the other rewrite";
        }
    }

    private static class LockedPuddles { static synchronized float computePuddle() { return 0; } }

    private static class UnlockedPuddles { static float computePuddle() { return 0; } }

    private static class Unlocked {
        boolean lineClearCollide(float a, float b, float c, float d, int e, zombie.iso.IsoMovingObject f, int g) { return false; }
    }

    private static class Locked {
        synchronized boolean lineClearCollide(float a, float b, float c, float d, int e, zombie.iso.IsoMovingObject f, int g) { return false; }
        synchronized zombie.iso.Vector2 getCollidepoint(float a, float b, float c, float d, int e, zombie.iso.IsoMovingObject f, int g) { return null; }
        synchronized boolean canStandAt(float a, float b, int c, zombie.vehicles.BaseVehicle d, int e) { return false; }
    }

    private static class LockedRequests {
        synchronized void addRequest() {}
        synchronized void cancelRequest() {}
    }

    private static class LockedCaches {
        private synchronized void initSurface() {}
        public synchronized boolean isFree(boolean b) { return b; }
        public synchronized boolean isNotBlocked(boolean b) { return b; }
    }

    private static class HalfLockedCaches {
        public synchronized boolean isFree(boolean b) { return b; }
        public boolean isNotBlocked(boolean b) { return b; }
    }

    private static class HalfLockedRequests {
        synchronized void addRequest() {}
        void cancelRequest() {}
    }

    /** A status line can say on while one class stayed stock, so the batch looks at the class it got. */
    static void batchNeedsTheLineChecksLocked() throws Exception {
        assert UpdateBatch.linesLocked(Locked.class);
        assert !UpdateBatch.linesLocked(Unlocked.class);
        assert !UpdateBatch.linesLocked(Class.forName("zombie.pathfind.PolygonalMap2", false, ClassLoader.getSystemClassLoader())) : "the stock class";
        // 8b-2 F-SHARED: the two publish-before-compute caches
        assert UpdateBatch.methodsLocked(LockedCaches.class, "initSurface") && UpdateBatch.methodsLocked(LockedCaches.class, "isFree", "isNotBlocked");
        assert !UpdateBatch.methodsLocked(HalfLockedCaches.class, "isFree", "isNotBlocked") && !UpdateBatch.methodsLocked(HalfLockedCaches.class, "initSurface") : "unlocked or absent";
        assert !UpdateBatch.methodsLocked(Class.forName("zombie.core.properties.PropertyContainer", false, ClassLoader.getSystemClassLoader()), "initSurface") : "the stock class";
        assert !UpdateBatch.methodsLocked(Class.forName("zombie.iso.IsoGridSquare", false, ClassLoader.getSystemClassLoader()), "isFree", "isNotBlocked") : "the stock class";
        assert UpdateBatch.requestsLocked(LockedRequests.class);
        assert !UpdateBatch.requestsLocked(HalfLockedRequests.class) && !UpdateBatch.requestsLocked(Unlocked.class);
        assert !UpdateBatch.requestsLocked(Class.forName("zombie.pathfind.nativeCode.PathfindNative", false, ClassLoader.getSystemClassLoader())) : "the stock class";
    }

    /** StateMachine.stateExecute catches and logs, so a task's throw may never leave it. */
    static void swallowedThrowLatches() {
        UpdateBatch.guard.on = true;
        var ran = new java.util.ArrayList<Integer>();
        var fake = new Fake() {
            @Override public void step(Object o, Object level) {
                int id = ((int[]) o)[2];
                if (id == 1) UpdateBatch.swallowed(new IllegalStateException("caught by the game"));
                synchronized (ran) { ran.add(id); }
            }
        };
        long before = UpdateBatch.failures;
        UpdateBatch.swallowed(new IllegalStateException("no batch runs"));
        assert UpdateBatch.guard.on && UpdateBatch.failures == before : "outside a batch it is stock's own error";
        UpdateBatch.run(objs(1, 1, 1), 1, null, fake);
        assert ran.size() == 3 : ran;
        assert !UpdateBatch.guard.on && UpdateBatch.failures == before + 1 : "the key is off after the batch";
    }

    static void soundQueueLockRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] out = PipeRewrites.soundQueueLock(FastTest.bytes(PipeRewrites.ZOMBIE_SOUNDS + ".class"), cl);
        assert out != null && ZombieMemoTest.verified(out) : "addCharacter rewritten and the class verifies";
        for (MethodModel m : ClassFile.of().parse(out).methods())
            assert ((m.flags().flagsMask() & ClassFile.ACC_SYNCHRONIZED) != 0) == m.methodName().equalsString("addCharacter") : m.methodName();
        assert PipeRewrites.soundQueueLock(FastTest.bytes(PipeRewrites.GROUPS + ".class"), cl) == null;
    }

    private static byte[] FastTransform_bytes(String internal) { return FastTest.bytes(internal + ".class"); }

    // ---- K2 physicsDefer, K3 emitterDefer ----

    // 8b-2 F-SOUND: without emitterDefer the characters' sound tick would run on workers, so the batch does not start
    static void batchNeedsEmitterDefer() {
        boolean on = UpdateBatch.guard.on, emitter = UpdateBatch.emitterOn;
        try {
            SelfTest.load("enabled=true\nentityUpdateParallel=true\nemitterDefer=false\n");
            UpdateBatch.init();
            assert !UpdateBatch.guard.on && !UpdateBatch.emitterOn;
            SelfTest.load("enabled=true\nentityUpdateParallel=true\n");
            UpdateBatch.init();
            assert UpdateBatch.guard.on && UpdateBatch.emitterOn : "emitterDefer is on by default";
        } finally {
            SelfTest.load("enabled=true\n");
            UpdateBatch.init();
            UpdateBatch.guard.on = on; UpdateBatch.emitterOn = emitter;
        }
    }

    // C-002: K7/K8 rewrite IsoMovingObject after playerLosFast added fields to it; the retransform can be refused, so they stay off while it is on
    static void moverBatchesRefusePlayerLosFast() {
        boolean sep = SepBatch.guard.on, post = PostBatch.guard.on;
        try {
            SelfTest.load("enabled=true\nseparateParallel=true\npostupdateParallel=true\nplayerLosFast=true\n");
            SepBatch.init(); PostBatch.init();
            assert !SepBatch.guard.on && !PostBatch.guard.on : "refused while playerLosFast is on";
            SelfTest.load("enabled=true\nseparateParallel=true\npostupdateParallel=true\nplayerLosFast=false\n");
            SepBatch.init(); PostBatch.init();
            assert SepBatch.guard.on && PostBatch.guard.on : "allowed with playerLosFast off";
        } finally {
            SelfTest.load("enabled=true\n");
            SepBatch.init(); PostBatch.init();
            SepBatch.guard.on = sep; PostBatch.guard.on = post;
        }
    }

    /** A fake whose step defers one call of each kind (the kinds in kinds[id]) and logs when each runs. */
    static class Defer extends Fake {
        final java.util.function.IntFunction<int[]> kinds;
        Defer(java.util.function.IntFunction<int[]> kinds) { this.kinds = kinds; }
        @Override public void step(Object o, Object level) {
            int id = ((int[]) o)[2];
            for (int k : kinds.apply(id)) {
                boolean q = UpdateBatch.defer(k, () -> log.add("run " + (k == 0 ? "ragdoll " : k == 1 ? "ballistics " : "emitter ") + id + " m" + mult));
                if (!q) log.add("inplace " + k + " " + id);
            }
            if (id % 2 == 0) UpdateBatch.capture(new Object[] {"Ev", id});
        }
    }

    static void deferOnlyOnTask() {
        assert !UpdateBatch.defer(UpdateBatch.RAGDOLL, () -> { throw new AssertionError(); }) : "off a task nothing is queued, the caller runs the stock body";
        assert !UpdateBatch.deferBallistics(null) && !UpdateBatch.deferRagdollVehicle(null, null, null) && !UpdateBatch.deferEmitter(null);
        Fake f = new Fake() {
            @Override public void step(Object o, Object level) { log.add("task " + UpdateBatch.defer(UpdateBatch.BALLISTICS, () -> log.add("drained"))); }
        };
        UpdateBatch.run(objs(0, 1), 2, null, f);
        assert f.log.contains("task true") && f.log.indexOf("drained") > f.log.indexOf("task true") : f.log;
        // an inline entity (kind 0) is not a task: nothing is queued for it
        Fake g = new Fake() {
            @Override public void step(Object o, Object level) { log.add("q " + UpdateBatch.defer(UpdateBatch.EMITTER, () -> { })); }
        };
        UpdateBatch.run(objs(0), 2, null, g);
        assert g.log.contains("q false") : g.log;
    }

    static void drainOrder() {
        Defer f = new Defer(id -> new int[] {2, 1, 0});   // each task defers an emitter, a ballistics call, a ragdoll test (in that order)
        UpdateBatch.run(objs(1, 1, 1), 4, null, f);
        java.util.List<String> runs = f.log.stream().filter(x -> x.startsWith("run ") || x.startsWith("fire")).toList();
        assert runs.equals(java.util.List.of(
            "run ragdoll 0 m4.0", "run ragdoll 1 m4.0", "run ragdoll 2 m4.0",
            "run ballistics 0 m4.0", "run ballistics 1 m4.0", "run ballistics 2 m4.0",
            "run emitter 0 m4.0", "run emitter 1 m4.0", "run emitter 2 m4.0",
            "fire 0", "fire 2")) : "ragdolls, ballistics, emitters in queue order under the bucket multiplier, then the Lua events: " + runs;
        assert f.mult == 1.0f;
        assert !UpdateBatch.batching;
    }

    static void forcedWithBatch() {
        SelfTest.load("enabled=true\n");
        Defer f = new Defer(id -> new int[] {0, 1});
        UpdateBatch.run(objs(1, 1), 2, null, f);
        assert f.log.stream().noneMatch(x -> x.startsWith("inplace")) : "the queue has no physicsDefer key: " + f.log;
        SelfTest.load("enabled=true\n");
    }

    static void emitterTests() {
        boolean was = UpdateBatch.emitterOn;
        try {
            UpdateBatch.emitterOn = false;
            Defer off = new Defer(id -> new int[0]) {
                @Override public void step(Object o, Object level) { log.add("def " + UpdateBatch.deferEmitter(null)); }
            };
            UpdateBatch.run(objs(1), 2, null, off);
            assert off.log.contains("def false") : "key off: in place";
            UpdateBatch.emitterOn = true;
            Fake on = new Fake() {   // emitterQueuedOnTask: the character goes to the slot; emitterDrainMultiplier: the drain runs under the bucket's multiplier
                @Override public void step(Object o, Object level) {
                    log.add("def " + UpdateBatch.defer(UpdateBatch.EMITTER, () -> log.add("emit m" + mult)));
                }
            };
            UpdateBatch.run(objs(1), 8, null, on);
            assert on.log.contains("def true") && on.log.contains("emit m8.0") : on.log;
            assert UpdateBatch.deferEmitter(null) == false : "emitterOffTaskInPlace: off a task the stock body runs";
        } finally { UpdateBatch.emitterOn = was; }
    }

    // ---- K6 schedulerClassifyParallel / schedulerFillParallel ----

    /** A fake scheduler: objects are int[] {id, miss}; the level is id % 3; level mods are 1, 4, 2. */
    static class FakeSched implements PipeBatch.Sched {
        static final int[] MODS = {1, 4, 2};
        final java.util.List<int[]> cell = new java.util.ArrayList<>();
        final java.util.List<java.util.List<java.util.List<Object>>> buckets = new java.util.ArrayList<>();
        int begins, fixes;
        int throwAt = -1, calls;
        FakeSched(int n) {
            for (int i = 0; i < n; i++) cell.add(new int[] {i * 7 + 1, i % 11 == 5 ? 1 : 0});
            for (int m : MODS) { var l = new java.util.ArrayList<java.util.List<Object>>(); for (int k = 0; k < m; k++) l.add(new java.util.ArrayList<>()); buckets.add(l); }
        }
        public void begin() { begins++; for (var l : buckets) for (var b : l) b.clear(); }
        public int objects(Object[][] into) {
            if (into[0].length < cell.size()) into[0] = new Object[cell.size()];
            for (int i = 0; i < cell.size(); i++) into[0][i] = cell.get(i);
            return cell.size();
        }
        public boolean missingSquare(Object o) { return ((int[]) o)[1] == 1; }
        public void fixSquare(Object o) { ((int[]) o)[1] = 0; fixes++; }
        public int level(Object o) {
            if (throwAt >= 0 && ++calls == throwAt) throw new IllegalStateException("boom");
            int[] e = (int[]) o;
            return e[1] == 1 ? 2 : e[0] % 3;   // an object with a missing square classifies differently from a fixed one
        }
        public int slot(Object o, int level) { return ((int[]) o)[0] % MODS[level]; }
        @SuppressWarnings("unchecked") public void add(int level, int slot, Object o) {
            buckets.get(level).get(slot < 0 ? ((int[]) o)[0] % MODS[level] : slot).add(o);
        }
        public java.util.List<?> list(int level, int slot) { return buckets.get(level).get(slot); }
        public int levels() { return 3; }
        public int mod(int level) { return MODS[level]; }
        String dump() { return buckets.toString().replaceAll("\\[I@[0-9a-f]+", "o"); }
        java.util.List<java.util.List<java.util.List<Object>>> ids() { return buckets; }
    }

    private static java.util.List<java.util.List<java.util.List<Integer>>> idsOf(FakeSched f) {
        var out = new java.util.ArrayList<java.util.List<java.util.List<Integer>>>();
        for (var l : f.buckets) { var lv = new java.util.ArrayList<java.util.List<Integer>>(); for (var b : l) lv.add(b.stream().map(o -> ((int[]) o)[0]).toList()); out.add(lv); }
        return out;
    }

    /** What stock does: for every object in order, fix a missing square, classify, file. */
    private static java.util.List<java.util.List<java.util.List<Integer>>> serialOf(int n) {
        FakeSched f = new FakeSched(n);
        f.begin();
        for (int[] o : f.cell) { if (f.missingSquare(o)) f.fixSquare(o); f.add(f.level(o), -1, o); }
        return idsOf(f);
    }

    static void schedTests() {
        boolean c = PipeBatch.classifyGuard.on, fl = PipeBatch.fillGuard.on, dc = PipeBatch.devClassify, df = PipeBatch.devFill;
        int ch = PipeBatch.chunk;
        try {
            for (int n : new int[] {0, 1, 5, 64, 65, 300}) {
                PipeBatch.chunk = 7;
                PipeBatch.classifyGuard.on = true; PipeBatch.fillGuard.on = false; PipeBatch.devClassify = true; PipeBatch.devFill = false;
                FakeSched a = new FakeSched(n);
                PipeBatch.run(a);   // classifyEqualsSerial
                assert idsOf(a).equals(serialOf(n)) : "classify, n=" + n;
                assert a.begins == 1;
                PipeBatch.fillGuard.on = true; PipeBatch.devFill = true;
                FakeSched b = new FakeSched(n);
                PipeBatch.run(b);   // fillEqualsSerial
                assert idsOf(b).equals(serialOf(n)) : "fill, n=" + n;
            }
            assert PipeBatch.classifyMismatches == 0 && PipeBatch.fillMismatches == 0 : "the dev checks found " + PipeBatch.classifyMismatches + " / " + PipeBatch.fillMismatches;
            // staleOnGameThread: an object whose classification would write (a stale animation player) is never classified on a
            // worker; the game thread classifies it in set order, and the buckets equal stock's
            for (boolean fill : new boolean[] {false, true}) {
                PipeBatch.chunk = 7;
                PipeBatch.classifyGuard.on = true; PipeBatch.fillGuard.on = fill; PipeBatch.devClassify = true; PipeBatch.devFill = fill;
                java.util.Set<Thread> classifiedOn = java.util.concurrent.ConcurrentHashMap.newKeySet();
                Thread game = Thread.currentThread();
                FakeSched st = new FakeSched(300) {
                    @Override public boolean writesOnClassify(Object o) { return ((int[]) o)[0] % 5 == 0; }
                    @Override public int level(Object o) { if (writesOnClassify(o)) classifiedOn.add(Thread.currentThread()); return super.level(o); }
                };
                long d0 = PipeBatch.deferred;
                PipeBatch.run(st);
                assert idsOf(st).equals(serialOf(300)) : "stale players: order, fill=" + fill;
                assert classifiedOn.equals(java.util.Set.of(game)) : "a stale player was classified on " + classifiedOn;
                assert PipeBatch.deferred > d0;
            }
            assert PipeBatch.classifyMismatches == 0 && PipeBatch.fillMismatches == 0 : "deferred objects are not dev mismatches";
            // a mismatch the dev check must see: a level that differs between the worker call and the game thread's call
            PipeBatch.fillGuard.on = false; PipeBatch.devFill = false;
            FakeSched flip = new FakeSched(10) {
                int k;
                @Override public int level(Object o) { return k++ < 10 ? 1 : 2; }
            };
            long before = PipeBatch.classifyMismatches;
            PipeBatch.run(flip);
            assert PipeBatch.classifyMismatches > before : "devSchedCheck counts a difference";
            PipeBatch.classifyMismatches = 0;
            // failureSerialFromThen: a task that throws latches the keys off, the frame is still finished serially and equal to stock
            PipeBatch.classifyGuard.on = true; PipeBatch.fillGuard.on = true; PipeBatch.devClassify = false; PipeBatch.devFill = false;
            FakeSched bad = new FakeSched(40);
            bad.throwAt = 3;
            PipeBatch.run(bad);
            assert idsOf(bad).equals(serialOf(40)) : "the failed frame is filed as stock files it";
            assert !PipeBatch.classifyGuard.on && !PipeBatch.fillGuard.on : "off for the session";
            assert !PipeBatch.enabled() && !PipeBatch.onStartFrame(null) : "from the next frame stock runs";
        } finally {
            PipeBatch.classifyGuard.on = c; PipeBatch.fillGuard.on = fl; PipeBatch.devClassify = dc; PipeBatch.devFill = df; PipeBatch.chunk = ch;
            PipeBatch.sched = null; PipeBatch.classifyMismatches = 0; PipeBatch.fillMismatches = 0;
        }
    }
}
