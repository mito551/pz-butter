package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;

/** Phase K tests (UpdateBatch, PipeRewrites, the K keys). */
final class PipeTest {
    private PipeTest() {}

    static void run() throws Exception {
        modelLockTests();
        updateBatchTests();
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
            positionSnapshotStable();
            perBucketMultiplier();
            workerThrowLatches();
            luaEventsReplayedInOrder();
            eventCaptureRewrite();
            deferOnlyOnTask();
            drainOrder();
            forcedWithBatch();
            emitterTests();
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

    static void calmFilterWhitelist() {
        Calm.Facts calm = new Calm.Facts(true, false, false, true, false, false, false, false, false, false, false, false, false, false, false, 20f);
        assert UpdateBatch.calmOk(calm);
        assert !UpdateBatch.calmOk(new Calm.Facts(true, false, false, false, false, false, false, false, false, false, false, false, false, false, false, 20f)) : "a state outside the list";
        assert !UpdateBatch.calmOk(new Calm.Facts(true, false, false, true, false, false, false, false, false, false, false, false, false, false, false, 11.9f)) : "a player within 12";
        assert !UpdateBatch.calmOk(new Calm.Facts(true, false, false, true, true, false, false, false, false, false, false, false, false, false, false, 20f)) : "a target";
        assert !UpdateBatch.calmOk(new Calm.Facts(true, false, false, true, false, false, true, false, false, false, false, false, false, false, false, 20f)) : "burning";
        assert !UpdateBatch.calmOk(new Calm.Facts(true, false, false, true, false, false, false, true, false, false, false, false, false, false, false, 20f)) : "ragdolled";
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

    private static byte[] FastTransform_bytes(String internal) { return FastTest.bytes(internal + ".class"); }

    // ---- K2 physicsDefer, K3 emitterDefer ----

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
        Settings.load(SelfTest.write("enabled=true\nphysicsDefer=false\n"));
        Defer f = new Defer(id -> new int[] {0, 1});
        UpdateBatch.run(objs(1, 1), 2, null, f);
        assert f.log.stream().noneMatch(x -> x.startsWith("inplace")) : "the queue does not look at the physicsDefer key: " + f.log;
        Settings.load(SelfTest.write("enabled=true\n"));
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
}
