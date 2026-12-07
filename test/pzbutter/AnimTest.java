package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;

final class AnimTest {
    static final String AP = "zombie/core/skinnedmodel/animation/AnimationPlayer";

    static void run() throws Exception {
        rewriteAddsMembers();
        updateInternalAsksDefer();
        guardOnEveryOpenMethod();
        ignoresOtherClasses();
        unknownShapeUntouched();
        deferOutsideWindowRunsStock();
        deferWithoutPoolRunsStock();
        deferQueuesAndFlushRunsOnce();
        skippedUpdateNotDeferred();
        touchForcesOnce();
        touchOffGameThreadIsNoOp();
        taskErrorReported();
        flushRunsEachOnceOnThePool();
        asyncFlush();
        bonesAskingForTheirOwnPlayer();
        ballisticsReaders();
    }

    static ClassModel rewritten() {
        byte[] tr = FastTransform.anim(FastTest.bytes(AP + ".class"), ClassLoader.getSystemClassLoader());
        assert tr != null;
        return ClassFile.of().parse(tr);
    }

    static String code(MethodModel m) { return m.code().orElseThrow().toDebugString(); }

    static void rewriteAddsMembers() {
        ClassModel a = ClassFile.of().parse(FastTest.bytes(AP + ".class")), b = rewritten();
        assert b.fields().size() == a.fields().size() + 3 && b.methods().size() == a.methods().size() + 1;
        assert b.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$pending") && f.fieldType().equalsString("Z"));
        assert b.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$dt") && f.fieldType().equalsString("F"));
        MethodModel bones = b.methods().stream().filter(m -> m.methodName().equalsString("pzb$bones")).findFirst().orElseThrow();
        assert bones.methodType().equalsString("(F)V") && code(bones).contains("updateAnimation_StandardAnimation") && !code(bones).contains("AnimBatch");
    }

    static void updateInternalAsksDefer() {
        String c = code(rewritten().methods().stream().filter(m -> m.methodName().equalsString("updateInternal")).findFirst().orElseThrow());
        int defer = c.indexOf("owner: pzbutter/AnimBatch, method name: defer"), stock = c.indexOf("updateAnimation_StandardAnimation"), ragdoll = c.indexOf("postUpdateRagdoll");
        assert defer > 0 && stock > defer && ragdoll > stock : c;                       // ask first, stock call kept after it, ragdoll step last
        assert c.indexOf("updateAnimation_StandardAnimation", stock + 1) < 0 : c;       // still exactly one stock call
    }

    static void guardOnEveryOpenMethod() {
        java.util.Set<String> open = java.util.Set.of("getIsoGameCharacter", "releaseRagdollController", "pzb$bones", "<init>");
        for (MethodModel m : rewritten().methods()) {
            if (m.code().isEmpty()) continue;
            int f = m.flags().flagsMask();
            boolean guarded = code(m).contains("owner: pzbutter/AnimBatch, method name: touch");
            boolean want = (f & (ClassFile.ACC_STATIC | ClassFile.ACC_PRIVATE)) == 0 && !open.contains(m.methodName().stringValue());
            assert guarded == want : m.methodName().stringValue();
        }
    }

    static void ignoresOtherClasses() {
        assert FastTransform.anim(FastTest.bytes("java/lang/Object.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void unknownShapeUntouched() {   // already rewritten once: the probe field is there
        byte[] once = FastTransform.anim(FastTest.bytes(AP + ".class"), ClassLoader.getSystemClassLoader());
        assert FastTransform.anim(once, ClassLoader.getSystemClassLoader()) == null;
    }

    /** A stand-in player: counts its bone-math runs. */
    static final class Fake {
        boolean pending, claimed, eligible = true, boom, skip; volatile java.util.concurrent.CountDownLatch gate; float dt, ranDt; final java.util.concurrent.atomic.AtomicInteger runs = new java.util.concurrent.atomic.AtomicInteger();
        volatile Thread ranOn;
        volatile Runnable inside;   // runs inside the bone math, as the rewritten accessors the bones call do
    }

    static final java.util.List<Object> failures = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    static final AnimBatch.Access FAKE = new AnimBatch.Access() {
        public boolean eligible(Object p) { return ((Fake) p).eligible; }
        public boolean pending(Object p) { return ((Fake) p).pending; }
        public void pending(Object p, boolean v) { ((Fake) p).pending = v; }
        public boolean claim(Object p) { Fake f = (Fake) p; synchronized (f) { if (!f.pending) return false; f.pending = false; return true; } }
        public boolean tryClaim(Object p) { Fake f = (Fake) p; synchronized (f) { if (f.claimed) return false; f.claimed = true; if (!f.pending) { f.claimed = false; return false; } return true; } }
        public void release(Object p) { Fake f = (Fake) p; synchronized (f) { f.pending = false; f.claimed = false; } }
        public float dt(Object p) { return ((Fake) p).dt; }
        public void dt(Object p, float v) { ((Fake) p).dt = v; }
        public void bones(Object p, float dt) { Fake f = (Fake) p; var in = f.inside; if (in != null) in.run(); var g = f.gate; if (g != null) { try { g.await(); } catch (InterruptedException e) { throw new RuntimeException(e); } } if (f.boom) throw new IllegalStateException("boom"); f.ranDt = dt; f.ranOn = Thread.currentThread(); f.runs.incrementAndGet(); }
        public void failed(Object p, Throwable t) { failures.add(p); }
        public boolean skipsThisUpdate(Object p) { return ((Fake) p).skip; }
    };

    /** Fresh state with the fake bound; pool = true pretends the pool runs. */
    static void setUp(boolean pool) {
        AnimBatch.resetForTest();
        failures.clear();
        AnimBatch.access = FAKE;
        AnimBatch.guard.on = true;
        FrameBatch.guard.on = pool;
    }

    static void tearDown() { AnimBatch.resetForTest(); AnimBatch.access = null; AnimBatch.guard.on = false; FrameBatch.guard.on = false; }

    static void deferOutsideWindowRunsStock() {
        setUp(true);
        Fake f = new Fake();
        assert !AnimBatch.defer(f, 0.5f) && !f.pending;          // no begin(): not collecting
        tearDown();
    }

    static void deferWithoutPoolRunsStock() {
        setUp(false);
        AnimBatch.begin();
        Fake f = new Fake();
        assert !AnimBatch.defer(f, 0.5f) && !f.pending;
        AnimBatch.flush();
        tearDown();
    }

    static void deferQueuesAndFlushRunsOnce() {
        setUp(true);
        AnimBatch.begin();
        Fake f = new Fake(), no = new Fake();
        no.eligible = false;
        assert AnimBatch.defer(f, 0.5f) && f.pending && f.runs.get() == 0;
        assert !AnimBatch.defer(no, 0.5f) && !no.pending;
        AnimBatch.flush();
        assert f.runs.get() == 1 && f.ranDt == 0.5f && !f.pending && AnimBatch.deferred == 1 && AnimBatch.batches == 1;
        AnimBatch.flush();                                         // empty: nothing happens
        assert f.runs.get() == 1 && AnimBatch.batches == 1;
        assert !AnimBatch.defer(f, 0.5f);                          // the window closed with flush
        tearDown();
    }

    /** An update the 8c-a anim skip thins out stays on the game thread with its skip; only full rebuilds are deferred. */
    static void skippedUpdateNotDeferred() {
        setUp(true);
        AnimBatch.begin();
        Fake f = new Fake();
        f.skip = true;
        assert !AnimBatch.defer(f, 0.5f) && !f.pending && AnimBatch.deferred == 0;
        f.skip = false;
        assert AnimBatch.defer(f, 0.5f) && f.pending;
        AnimBatch.flush();
        assert f.runs.get() == 1;
        tearDown();
    }

    static void touchForcesOnce() {
        setUp(true);
        AnimBatch.begin();
        Fake f = new Fake();
        assert AnimBatch.defer(f, 0.25f);
        AnimBatch.touch(f);
        assert f.runs.get() == 1 && f.ranDt == 0.25f && !f.pending && AnimBatch.forced == 1;
        AnimBatch.touch(f);                                        // not pending: nothing
        assert AnimBatch.defer(f, 0.75f);                          // deferred again in the same loop
        assert AnimBatch.defer(f, 1.0f) && f.runs.get() == 2 && f.ranDt == 0.75f;   // already pending: the old one runs first
        AnimBatch.flush();
        assert f.runs.get() == 3 && f.ranDt == 1.0f;
        tearDown();
    }

    static void touchOffGameThreadIsNoOp() throws Exception {
        setUp(true);
        AnimBatch.begin();
        Fake f = new Fake();
        assert AnimBatch.defer(f, 0.5f);
        Thread other = new Thread(() -> AnimBatch.touch(f));
        other.start(); other.join();
        assert f.runs.get() == 0 && f.pending;
        AnimBatch.flush();
        assert f.runs.get() == 1;
        tearDown();
    }

    static void taskErrorReported() {
        setUp(true);
        AnimBatch.begin();
        Fake good = new Fake(), bad = new Fake(), good2 = new Fake();
        bad.boom = true;
        assert AnimBatch.defer(good, 0.5f) && AnimBatch.defer(bad, 0.5f) && AnimBatch.defer(good2, 0.5f);
        AnimBatch.flush();
        assert good.runs.get() == 1 && good2.runs.get() == 1 && failures.size() == 1 && failures.get(0) == bad;
        assert AnimBatch.guard.on;                                 // a game error is not our failure
        tearDown();
    }

    static void flushRunsEachOnceOnThePool() throws Exception {
        setUp(true);
        LuaGate.resetForTest(); LuaGate.guard.on = true; LuaGate.claim();
        FrameBatch.start(4);                                       // sets FrameBatch.guard.on itself when the pool runs
        try {
            AnimBatch.begin();
            Fake[] fs = new Fake[1000];
            for (int i = 0; i < fs.length; i++) { fs[i] = new Fake(); assert AnimBatch.defer(fs[i], i); }
            AnimBatch.flush();
            for (int i = 0; i < fs.length; i++) assert fs[i].runs.get() == 1 && fs[i].ranDt == i && !fs[i].pending : i;
        } finally { FrameBatch.stopForTest(); tearDown(); LuaGate.resetForTest(); }
    }

    /** animBatchAsync: flush returns while a worker is blocked in a zombie's bones; a read of that zombie waits for it (no double compute, no early read); the next begin() joins. */
    /** C-176: an accessor the bones themselves call touches the player being computed; it must not wait for its own batch entry (it hung every worker for 2 s a call). */
    static void bonesAskingForTheirOwnPlayer() {
        setUp(true);
        AnimBatch.asyncOn = true;
        try {
            Fake f = new Fake();
            f.inside = () -> AnimBatch.touch(f);
            AnimBatch.begin();
            assert AnimBatch.defer(f, 0.5f) && f.pending;
            long t0 = System.nanoTime();
            AnimBatch.touch(f);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            assert f.runs.get() == 1 && !f.pending : "the bones ran once";
            assert ms < 500 : "the nested touch waited " + ms + " ms for its own player";
        } finally { AnimBatch.asyncOn = false; tearDown(); }
    }

    static void asyncFlush() throws Exception {
        setUp(true);
        LuaGate.resetForTest(); LuaGate.guard.on = true; LuaGate.claim();
        FrameBatch.start(3);
        AnimBatch.asyncOn = true;
        try {
            AnimBatch.begin();
            Fake blocked = new Fake(), other = new Fake(), unstarted = new Fake();
            java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
            blocked.gate = gate;
            assert AnimBatch.defer(blocked, 1f) && AnimBatch.defer(other, 2f);
            AnimBatch.flush();
            assert AnimBatch.flying : "flush left the batch running";
            long t0 = System.nanoTime();
            while (other.runs.get() == 0 && System.nanoTime() - t0 < 2_000_000_000L) Thread.sleep(1);
            assert other.runs.get() == 1 : "the other zombie's bones were built behind the frame";
            // a reader of the blocked zombie waits for the worker that holds it
            Thread reader = new Thread(() -> AnimBatch.touch(blocked));   // not the owner: waits, never computes
            reader.start();
            Thread.sleep(50);
            assert reader.isAlive() && blocked.runs.get() == 0 : "the reader waits while the worker is inside the bones";
            gate.countDown();
            reader.join(2000);
            assert !reader.isAlive() && blocked.runs.get() == 1 && !blocked.pending : "finished bones, computed once: " + blocked.runs.get();
            AnimBatch.begin();                                             // joins the batch
            assert !AnimBatch.flying && blocked.runs.get() == 1 && other.runs.get() == 1 : "no double compute";
            // a zombie no worker has started is computed on the spot by the game thread's read
            assert AnimBatch.defer(unstarted, 3f);
            AnimBatch.touch(unstarted);
            assert unstarted.runs.get() == 1 && !unstarted.pending && AnimBatch.forced >= 1;
            AnimBatch.flush();
            AnimBatch.join();
            assert unstarted.runs.get() == 1 : "the queued entry of a computed zombie does nothing";
        } finally { AnimBatch.asyncOn = false; FrameBatch.stopForTest(); tearDown(); LuaGate.resetForTest(); }
    }

    static void ballisticsReaders() throws Exception {
        byte[] b = FastTest.bytes("zombie/core/physics/BallisticsTarget.class");
        byte[] out = FastTransform.ballisticsReaders(b, ClassLoader.getSystemClassLoader());
        assert out != null : "BallisticsTarget reads boneTransforms directly";
        int touches = 0;
        for (var mm : java.lang.classfile.ClassFile.of().parse(out).methods()) if (mm.code().isPresent())
            for (var e : mm.code().get()) if (e instanceof java.lang.classfile.instruction.InvokeInstruction ii && ii.owner().asInternalName().equals("pzbutter/AnimBatch")) touches++;
        assert touches == 3 : "one touch before each of the 3 reads: " + touches;
        assert FastTransform.ballisticsReaders(out, ClassLoader.getSystemClassLoader()) == null : "once";
    }
}
