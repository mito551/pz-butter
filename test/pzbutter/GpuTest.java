package pzbutter;

/** Plan 9 checks (sprite buffers and GPU; Task 1: keys and template, Task 2: size classes, Task 3: combined texture release, Task 4: batch size, Task 5 was fast quads, dropped). Run from SelfTest.main. Later tasks append their calls to runAll(). */
final class GpuTest {
    private GpuTest() {}

    static void run() throws Exception {
        try { runAll(); }
        catch (Exception | Error e) { throw e; }
        catch (Throwable t) { throw new Exception(t); }
        uniformCache();
        texParamCache();
    }

    static void runAll() throws Throwable {
        plan9KeysDefaults();
        settingsTemplateHasPlan9Keys();
        releaseGivesBackTheReplacedTexture();
        releaseHeldWhileInstanced();
        releaseSkipsTextureAlreadyPooled();
        releaseNothingWhenNullOrOff();
        releaseTexturesOfDroppedModels();
        inPoolReadsCombinerFreeList();
        batchKbZeroInstallsNothing();
        batchSizesAndClamp();
        batchInstallsOnEmptyBuffers();
        batchKeepsBuffersMidBatch();
        quadFastSameBytes();
        sizeClassTable();
        orphanReallocsOnClassChange();
        subdataOnlyGrows();
        uploadGuardTripsAfterThree();
        sizeClassesOffPassesThrough();
        uploadUsesClassesOnTheGlThread();
        uploadPassesOffThread();
        sizeClassInitReadsKeys();
        removedFastQuadsKeyIsKept();
        namePoolHandsOutDriverNames();
        shapeMemoNeverRemembersIncomplete();
        uniformCacheDropsRelinkedProgram();
        programRecordUnknownPassesThrough();
        checkCounterCadence();
        noSyncShimsAnswerFromRecords();
        fboStatusOnlyInsideInit();
        noSyncOffOrOtherThreadAsks();
        if (!SelfTest.lean) { bakeNoSyncCheckLogsMismatch(); bakeNoSyncCheckCorrectsUniformAndStatus(); }
        noSyncStalePendingIsNotTaken();
        stateRecordAnswersBindingsAndViewport();
        stateRecordFollowsTargetsAndDeletes();
        stateCheckCorrectsViewportAndBinding();
        stateOffOrNeedsNoSyncTouchesNothing();
        noSyncInitReadsKeys();
        noSyncHoldersTargetStock();
        gpuTimerReadsThreeFramesLate();
        segments();
        segmentMissing();
        notReadyCounts();
        gpuTimerSkipsUnavailable();
        gpuLoadFeedsBudget();
        gpuTimerIncompleteAndNotCapable();
        gpuTimerShimsGateOnThreadAndKey();
        gpuTimerInitNeedsAdaptive();
        bakeLoadSeesRenderThread();
        bakeFencePacing();
        bakeSpanIsTimed();
        gpuShimsOffTouchNothing();
        if (!SelfTest.lean) { gpuStatsLineCountsTheMinute(); gpuStatsTickCadence(); gpuStatsInitReadsKey(); }
    }

    static final String[] PLAN9_FLAGS = SelfTest.known("smartTextureRelease", "bakeNoSync", "bakeNoSyncCheck", "bakeNoSyncState", "bakeBudgetGpu", "gpuStats");

    static void plan9KeysDefaults() {
        SelfTest.load(Settings.render(new java.util.Properties()).replace("\nenabled=false\n", "\nenabled=true\n"));
        for (String k : PLAN9_FLAGS) assert !Settings.flag(k) : k;
        assert Settings.num("vboBatchKb") == 0;
        assert Settings.num("vboSizeClassMinKb") == 64 && Settings.text("vboSizeClasses").equals("orphan");
    }

    static void settingsTemplateHasPlan9Keys() {
        String t = Settings.render(new java.util.Properties());
        for (String k : SelfTest.known("vboBatchKb=0",
                "vboSizeClasses=orphan", "vboSizeClassMinKb=64", "smartTextureRelease=false", "bakeNoSync=false",
                "bakeNoSyncCheck=false", "bakeBudgetGpu=false", "gpuStats=false"))
            assert SelfTest.dflt(k) : k;
    }

    // ---- Task 3: smartTextureRelease ----

    static void releaseGivesBackTheReplacedTexture() {
        SmartRelease.resetForTest(); SmartRelease.guard.on = true;
        zombie.core.textures.SmartTexture st = new zombie.core.textures.SmartTexture();   // headless-constructible (research Surprise 5)
        zombie.core.textures.SmartTexture old = new zombie.core.textures.SmartTexture();
        st.result = old;
        java.util.List<Object> got = new java.util.ArrayList<>();
        SmartRelease.pooled = t -> false;
        SmartRelease.release = got::add;
        Object before = GpuPatches.smartBefore(st);
        assert before == old && got.isEmpty() && st.result == old : "nothing is given back before the new one is there";
        GpuPatches.smartAfter(st, before);   // the composite failed, or got the same texture again
        assert got.isEmpty() && st.result == old && SmartRelease.released == 0 : "the old picture stays";
        composite(st);
        assert got.size() == 1 && got.get(0) == old && st.result != null && st.result != old && SmartRelease.released == 1;
        SmartRelease.resetForTest();
    }

    /** What the game's calculate and our two hooks do together: another texture takes the place of the old one. */
    private static void composite(zombie.core.textures.SmartTexture st) {
        Object before = GpuPatches.smartBefore(st);
        st.result = new zombie.core.textures.SmartTexture();
        GpuPatches.smartAfter(st, before);
    }

    // C-270: with the instanced path on, an old result waits 400 ms before it goes back to the pool
    static void releaseHeldWhileInstanced() {
        SmartRelease.resetForTest(); SmartRelease.guard.on = true;
        long[] t = {1_000_000_000L};
        SmartRelease.now = () -> t[0];
        SmartRelease.instancedOn = () -> true;
        zombie.core.textures.SmartTexture st = new zombie.core.textures.SmartTexture(), old = new zombie.core.textures.SmartTexture();
        st.result = old;
        java.util.List<Object> got = new java.util.ArrayList<>();
        SmartRelease.pooled = x -> false;
        SmartRelease.release = got::add;
        composite(st);
        assert got.isEmpty() && st.result != old && SmartRelease.released == 0 : "held, not released at once";
        t[0] += 399_000_000L;
        SmartRelease.drainHeld(t[0]);
        assert got.isEmpty() : "still held at 399 ms";
        t[0] += 1_000_000L;
        SmartRelease.drainHeld(t[0]);
        assert got.size() == 1 && got.get(0) == old && SmartRelease.heldReleased == 1 : "released at 400 ms";
        // destroy gave it back while it waited: not released again
        zombie.core.textures.SmartTexture st2 = new zombie.core.textures.SmartTexture(), old2 = new zombie.core.textures.SmartTexture();
        st2.result = old2;
        SmartRelease.pooled = x -> false;
        composite(st2);
        SmartRelease.pooled = x -> x == old2;
        SmartRelease.release = x -> { throw new AssertionError("released twice"); };
        t[0] += 500_000_000L;
        SmartRelease.drainHeld(t[0]);
        assert SmartRelease.heldDropped == 1 : "dropped, already pooled";
        // the instanced path off: at once, as before
        SmartRelease.instancedOn = () -> false;
        zombie.core.textures.SmartTexture st3 = new zombie.core.textures.SmartTexture(), old3 = new zombie.core.textures.SmartTexture();
        st3.result = old3;
        SmartRelease.pooled = x -> false;
        got.clear();
        SmartRelease.release = got::add;
        composite(st3);
        assert got.size() == 1 && got.get(0) == old3 : "no instanced path: immediate";
        SmartRelease.resetForTest();
    }

    static void releaseSkipsTextureAlreadyPooled() {
        SmartRelease.resetForTest(); SmartRelease.guard.on = true;
        zombie.core.textures.SmartTexture st = new zombie.core.textures.SmartTexture(), old = new zombie.core.textures.SmartTexture();
        st.result = old;
        SmartRelease.pooled = t -> t == old;
        SmartRelease.release = t -> { throw new AssertionError("released twice"); };
        composite(st);
        assert SmartRelease.skipped == 1 && SmartRelease.released == 0;
        SmartRelease.resetForTest();
    }

    static void releaseNothingWhenNullOrOff() {
        SmartRelease.resetForTest();
        zombie.core.textures.SmartTexture st = new zombie.core.textures.SmartTexture(), old = new zombie.core.textures.SmartTexture();
        st.result = old;
        SmartRelease.release = t -> { throw new AssertionError("off"); };
        composite(st);                       // key off
        SmartRelease.guard.on = true; st.result = null;
        composite(st);
        GpuPatches.smartAfter(null, GpuPatches.smartBefore(null));
        assert SmartRelease.released == 0;
        SmartRelease.resetForTest();
    }

    /** A model that is dropped without its reset: its texture is destroyed once the model is garbage; one the game destroyed itself is left alone. */
    static void releaseTexturesOfDroppedModels() throws Exception {
        SmartRelease.resetForTest(); SmartRelease.guard.on = true;
        var u = ModScanTest.unsafe();
        Class<?> model = zombie.core.skinnedmodel.model.ModelInstance.class;
        var destroyed = new java.util.ArrayList<Object>();
        class Tex extends zombie.core.textures.SmartTexture {
            @Override public void destroy() { GpuPatches.onSmartDestroy(this); destroyed.add(this); }
        }
        Tex lost = new Tex(), inTime = new Tex(), used = new Tex();
        SmartRelease.owned((zombie.core.skinnedmodel.model.ModelInstance) u.allocateInstance(model), lost);
        SmartRelease.owned((zombie.core.skinnedmodel.model.ModelInstance) u.allocateInstance(model), inTime);
        var alive = (zombie.core.skinnedmodel.model.ModelInstance) u.allocateInstance(model);
        SmartRelease.owned(alive, used);
        inTime.destroy();
        destroyed.clear();
        for (int i = 0; i < 100 && destroyed.isEmpty(); i++) { System.gc(); Thread.sleep(10); SmartRelease.drainDropped(); }
        assert destroyed.size() == 1 && destroyed.get(0) == lost : destroyed.size();
        assert SmartRelease.inUse().equals("1 in use, 0.0 MiB") : SmartRelease.inUse();
        java.lang.ref.Reference.reachabilityFence(alive);
        SmartRelease.resetForTest();

        for (String[] c : new String[][] {{"zombie/core/skinnedmodel/model/ModelInstanceTextureCreator", "render()V", "3"},
                {"zombie/characters/EquippedTextureCreator", "updateTexture(Lzombie/core/skinnedmodel/model/ModelInstance;F)V", "1"}}) {
            byte[] b = SmartRelease.noteOwners(FastTest.bytes(c[0] + ".class"), GpuTest.class.getClassLoader(), c[0], c[1], Integer.parseInt(c[2]));
            ZombieMemoTest.verified(b);
            assert XmlShareTest.count(b, "pzbutter/SmartRelease", "owned") == Integer.parseInt(c[2]) : c[0];
        }
    }

    static void inPoolReadsCombinerFreeList() {
        zombie.core.textures.SmartTexture t = new zombie.core.textures.SmartTexture();
        assert !SmartRelease.inPool(t);                        // headless combiner: no pool entry for 0 x 0
    }

    // ---- Task 4: vboBatchKb ----

    static Object field(Object o, String f) throws Exception { java.lang.reflect.Field x = o.getClass().getDeclaredField(f); x.setAccessible(true); return x.get(o); }

    static void setField(Object o, String f, Object v) throws Exception { java.lang.reflect.Field x = o.getClass().getDeclaredField(f); x.setAccessible(true); x.set(o, v); }

    /**
     * A headless VBORenderer in the state a batch starts from: stock 4 KB buffers, the stock format set (through the private setFormat,
     * without the advice), and a mode 7 run in progress, so addQuad writes into it. Never flushes (research Surprise 5).
     */
    static zombie.core.opengl.VBORenderer vbo() throws Exception {
        zombie.core.opengl.VBORenderer r = new zombie.core.opengl.VBORenderer();
        setField(r, "elements", java.nio.ByteBuffer.allocateDirect(4096).order(java.nio.ByteOrder.nativeOrder()));
        setField(r, "indices", java.nio.ByteBuffer.allocateDirect(1024).order(java.nio.ByteOrder.nativeOrder()));
        Class<?> rc = Class.forName("zombie.core.opengl.VBORenderer$Run");
        java.lang.reflect.Constructor<?> c = rc.getDeclaredConstructors()[0]; c.setAccessible(true);
        Object run = c.getParameterCount() == 0 ? c.newInstance() : c.newInstance(r);
        setField(run, "mode", 7);
        setField(run, "format", r.formatPositionColorUv);
        java.lang.reflect.Method sf = zombie.core.opengl.VBORenderer.class.getDeclaredMethod("setFormat", zombie.core.skinnedmodel.model.VertexBufferObject.VertexFormat.class);
        sf.setAccessible(true); sf.invoke(r, r.formatPositionColorUv);
        setField(r, "runInProgress", run);
        return r;
    }

    /** The private setFormat as the game calls it, then the shim the advice runs after it (the advice is not woven in tests). */
    static void callSetFormat(zombie.core.opengl.VBORenderer r) throws Exception {
        java.lang.reflect.Method m = zombie.core.opengl.VBORenderer.class.getDeclaredMethod("setFormat", zombie.core.skinnedmodel.model.VertexBufferObject.VertexFormat.class);
        m.setAccessible(true); m.invoke(r, r.formatPositionColorUv);
        GpuPatches.onVboFormat(r);
    }

    static void batchKbZeroInstallsNothing() throws Exception {
        BatchSize.resetForTest();
        zombie.core.opengl.VBORenderer r = vbo();
        callSetFormat(r);
        assert ((java.nio.ByteBuffer) field(r, "elements")).capacity() == 4096 && (int) field(r, "numElements") == 4096 / 36;
    }

    static void batchSizesAndClamp() {
        SelfTest.load("enabled=true\nvboBatchKb=1\n"); BatchSize.init(); assert BatchSize.kb == 8;
        SelfTest.load("enabled=true\nvboBatchKb=99999\n"); BatchSize.init(); assert BatchSize.kb == 1792;
        assert BatchSize.elementBytes(1792) / 28 == 65536 && BatchSize.indexBytes(1792) == 2 * 65536 + 16;
        SelfTest.load("enabled=false\nvboBatchKb=512\n"); BatchSize.init(); assert BatchSize.kb == 0 && !BatchSize.guard.on;
        BatchSize.resetForTest();
    }

    static void batchInstallsOnEmptyBuffers() throws Exception {
        BatchSize.resetForTest(); BatchSize.kb = 64; BatchSize.guard.on = true;
        zombie.core.opengl.VBORenderer r = vbo();
        callSetFormat(r);
        java.nio.ByteBuffer e = (java.nio.ByteBuffer) field(r, "elements");
        assert e.capacity() == 65536 && e.order() == java.nio.ByteOrder.nativeOrder() && (int) field(r, "numElements") == 65536 / 36;
        assert ((java.nio.ByteBuffer) field(r, "indices")).capacity() == BatchSize.indexBytes(64);
        BatchSize.resetForTest();
    }

    static void batchKeepsBuffersMidBatch() throws Exception {
        BatchSize.resetForTest(); BatchSize.kb = 64; BatchSize.guard.on = true;
        zombie.core.opengl.VBORenderer r = vbo();
        r.addQuad(0, 0, 0, 0, 0, 1, 0, 0, 1, 0, 1, 1, 0, 1, 1, 0, 1, 0, 0, 1, 1f, 1f, 1f, 1f);   // 144 bytes written, no flush
        callSetFormat(r);
        assert ((java.nio.ByteBuffer) field(r, "elements")).capacity() == 4096;
        BatchSize.resetForTest();
    }

    /** Plan 33 D7: the fast quad leaves the bytes, indices, position and vertex count the game's four addElement calls leave. */
    static void quadFastSameBytes() throws Exception {
        byte[] out = VboQuad.rewrite(FastTest.bytes(VboQuad.CLASS + ".class"), ClassLoader.getSystemClassLoader());
        assert out != null && FastTransform.verifyError(out, ClassLoader.getSystemClassLoader()) == null : "vboQuadFast verifies";
        assert VboQuad.rewrite(FastTest.bytes("zombie/GameWindow.class"), ClassLoader.getSystemClassLoader()) == null;
        zombie.core.opengl.VBORenderer stock = vbo(), fast = vbo();
        for (zombie.core.opengl.VBORenderer r : new zombie.core.opengl.VBORenderer[] {stock, fast}) { setField(r, "dx", 3.5f); setField(r, "dy", -2f); setField(r, "dz", 0.25f); }
        boolean was = VboQuad.guard.on;
        VboQuad.guard.on = true;
        try {
            java.util.Random rnd = new java.util.Random(7);
            int size = (int) field(stock, "elementSize"), room = (int) field(stock, "numElements") / 4;
            for (int q = 0; q < room; q++) {
                float[] f = new float[24];
                for (int i = 0; i < 24; i++) f[i] = i == 3 && q == 1 ? Float.NaN : rnd.nextFloat() * 100 - 50;
                stock.addQuad(f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7], f[8], f[9], f[10], f[11], f[12], f[13], f[14], f[15], f[16], f[17], f[18], f[19], f[20], f[21], f[22], f[23]);
                assert VboQuad.write(fast, f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7], f[8], f[9], f[10], f[11], f[12], f[13], f[14], f[15], f[16], f[17], f[18], f[19], f[20], f[21], f[22], f[23]) : "quad " + q + " of " + room;
            }
            for (String name : new String[] {"elements", "indices"}) {
                java.nio.ByteBuffer a = (java.nio.ByteBuffer) field(stock, name), b = (java.nio.ByteBuffer) field(fast, name);
                assert a.position() == b.position() && a.duplicate().flip().equals(b.duplicate().flip()) : name + " " + a.position() + " " + b.position();
            }
            assert (int) field(field(stock, "runInProgress"), "vertexCount") == (int) field(field(fast, "runInProgress"), "vertexCount");
            int full = ((java.nio.ByteBuffer) field(fast, "elements")).position();
            assert !VboQuad.write(fast, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1) : "no room: the game flushes";
            assert ((java.nio.ByteBuffer) field(fast, "elements")).position() == full && size > 0;
            zombie.core.opengl.VBORenderer lines = vbo();
            for (int mode : new int[] {1, 4}) {
                setField(field(lines, "runInProgress"), "mode", mode);
                assert !VboQuad.write(lines, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1) : "mode " + mode + " is the game's";
                assert ((java.nio.ByteBuffer) field(lines, "elements")).position() == 0;
            }
            assert VboQuad.guard.on : "no failure";
        } finally { VboQuad.guard.on = was; }
    }

    // ---- Task 2: vboSizeClasses ----

    static final class FakeUploader implements UploadSizer.Uploader {
        final StringBuilder log = new StringBuilder();
        public void alloc(int type, long bytes, int usage) { log.append("A").append(bytes).append(' '); }
        public void sub(int type, java.nio.ByteBuffer d) { log.append("S").append(d.remaining()).append(' '); }
        public void stock(int type, java.nio.ByteBuffer d, int usage) { log.append("G").append(d.remaining()).append(' '); }
    }

    static void sizeClassTable() {
        long m = 65536;
        assert UploadSizer.sizeClass(1, m) == m && UploadSizer.sizeClass(m, m) == m && UploadSizer.sizeClass(m + 1, m) == 131072;
        assert UploadSizer.sizeClass(131072, m) == 131072 && UploadSizer.sizeClass(1_000_000, m) == 1 << 20;
        assert UploadSizer.sizeClass(Long.MAX_VALUE, m) == Long.MAX_VALUE;
    }

    static void orphanReallocsOnClassChange() {
        int O = UploadSizer.ORPHAN, A = UploadSizer.ALLOC, R = UploadSizer.RESPEC;
        assert UploadSizer.decide(false, false, 0, 4096, 65536, O) == A;
        assert UploadSizer.decide(true, false, 65536, 4096, 65536, O) == R;
        assert UploadSizer.decide(true, false, 131072, 4096, 65536, O) == A;      // orphan follows the class down as well
        assert UploadSizer.decide(true, true, 65536, 4096, 65536, O) == A;        // a new GL name never inherits a capacity
    }

    static void subdataOnlyGrows() {
        int S = UploadSizer.SUBDATA;
        assert UploadSizer.decide(true, false, 131072, 4096, 65536, S) == UploadSizer.SUB;
        assert UploadSizer.decide(true, false, 65536, 70000, 131072, S) == UploadSizer.ALLOC;
    }

    static void uploadGuardTripsAfterThree() {
        UploadSizer.Guard3 g = new UploadSizer.Guard3();
        long s = 1_000_000_000L, t = 0;
        for (int w = 0; w < 2; w++) { assert !g.add(300_000_000L, t += s); }      // two windows over 250 ms/s
        assert !g.add(100_000_000L, t += s);                                     // one under: the count restarts
        assert !g.add(300_000_000L, t += s) && !g.add(300_000_000L, t += s) && g.add(300_000_000L, t += s);
    }

    static void sizeClassesOffPassesThrough() {
        UploadSizer.resetForTest();
        assert !GpuPatches.onBufferData(null, null) && UploadSizer.uploads == 0;
    }

    static void uploadUsesClassesOnTheGlThread() throws Exception {
        UploadSizer.resetForTest(); FakeUploader f = new FakeUploader(); UploadSizer.gl = f;
        zombie.core.VBO.IGLBufferObject was = zombie.core.VBO.GLVertexBufferObject.funcs;
        zombie.core.VBO.GLVertexBufferObject.funcs = new zombie.core.VBO.GLBufferObject15();
        Thread was2 = PresentLog.renderThread; PresentLog.renderThread = Thread.currentThread();
        try {
            UploadSizer.mode = UploadSizer.ORPHAN; UploadSizer.minBytes = 65536; UploadSizer.guard.on = true;
            zombie.core.VBO.GLVertexBufferObject v = new zombie.core.VBO.GLVertexBufferObject(4096, 34962, 35040);   // no GL in the constructor
            assert GpuPatches.onBufferData(v, java.nio.ByteBuffer.allocateDirect(4000));
            assert GpuPatches.onBufferData(v, java.nio.ByteBuffer.allocateDirect(3000));
            assert GpuPatches.onBufferData(v, java.nio.ByteBuffer.allocateDirect(100_000));
            assert f.log.toString().equals("A65536 S4000 A65536 S3000 A131072 S100000 ") : f.log;   // orphan: same size re-specified (A65536), then a class up
            assert UploadSizer.uploads == 3 && UploadSizer.reallocs == 2;
            assert !GpuPatches.onBufferData(v, java.nio.ByteBuffer.allocateDirect(0));            // empty: stock
            // subdata: a smaller batch writes into the bigger storage, a bigger one allocates the next class
            UploadSizer.mode = UploadSizer.SUBDATA; f.log.setLength(0);
            assert GpuPatches.onBufferData(v, java.nio.ByteBuffer.allocateDirect(500));
            assert GpuPatches.onBufferData(v, java.nio.ByteBuffer.allocateDirect(200_000));
            assert f.log.toString().equals("S500 A262144 S200000 ") : f.log;
            // after the lag guard: 500 batches the game's way, then the quicker way stays
            for (boolean back : new boolean[] {false, true}) {
                f.log.setLength(0);
                UploadSizer.resetForTest(); UploadSizer.gl = f; UploadSizer.mode = UploadSizer.SUBDATA; UploadSizer.guard.on = true;
                assert GpuPatches.onBufferData(v, java.nio.ByteBuffer.allocateDirect(500)) && f.log.toString().equals("A65536 S500 ");   // known before the trial: its size is forgotten in it
                f.log.setLength(0);
                UploadSizer.tryStock(back ? 1e12 : 0);
                for (int i = 0; i < UploadSizer.TRIAL; i++) assert GpuPatches.onBufferData(v, java.nio.ByteBuffer.allocateDirect(7));
                assert f.log.toString().equals("G7 ".repeat(UploadSizer.TRIAL));
                assert UploadSizer.guard.on != back;
                f.log.setLength(0);
                assert GpuPatches.onBufferData(v, java.nio.ByteBuffer.allocateDirect(500)) != back && f.log.toString().equals(back ? "" : "A65536 S500 ") : f.log;
            }
            // a funcs that is not GLBufferObject15 leaves the upload to the game
            zombie.core.VBO.GLVertexBufferObject.funcs = null;
            assert !GpuPatches.onBufferData(v, java.nio.ByteBuffer.allocateDirect(10));
        } finally {
            zombie.core.VBO.GLVertexBufferObject.funcs = was; PresentLog.renderThread = was2; UploadSizer.resetForTest();
        }
    }

    static void uploadPassesOffThread() throws Exception {
        UploadSizer.resetForTest(); FakeUploader f = new FakeUploader(); UploadSizer.gl = f;
        Thread was = PresentLog.renderThread; PresentLog.renderThread = Thread.currentThread();
        try {
            UploadSizer.mode = UploadSizer.ORPHAN; UploadSizer.guard.on = true;
            boolean[] got = new boolean[1];
            Thread t = new Thread(() -> got[0] = GpuPatches.onBufferData(null, java.nio.ByteBuffer.allocateDirect(10)));
            t.start(); t.join(5000);
            assert !got[0] && UploadSizer.passed == 1 && f.log.length() == 0;
        } finally { PresentLog.renderThread = was; UploadSizer.resetForTest(); }
    }

    static void sizeClassInitReadsKeys() {
        SelfTest.load("enabled=true\nvboSizeClasses=Subdata\nvboSizeClassMinKb=100\n"); UploadSizer.init();
        assert UploadSizer.mode == UploadSizer.SUBDATA && UploadSizer.minBytes == 64 * 1024 && UploadSizer.guard.on;
        SelfTest.load("enabled=true\nvboSizeClasses=orphan\nvboSizeClassMinKb=1\n"); UploadSizer.init();
        assert UploadSizer.mode == UploadSizer.ORPHAN && UploadSizer.minBytes == 4 * 1024;
        SelfTest.load("enabled=true\nvboSizeClasses=banana\n"); UploadSizer.init();
        assert UploadSizer.mode == UploadSizer.OFF && !UploadSizer.guard.on;
        SelfTest.load("enabled=false\nvboSizeClasses=orphan\n"); UploadSizer.init();
        assert UploadSizer.mode == UploadSizer.OFF && !UploadSizer.guard.on;
        SelfTest.load("enabled=true\n");
        UploadSizer.resetForTest();
    }

    // vboFastQuads was dropped (no gain on the hooked path): a settings file that still names it loses the line (Plan 38: unknown lines are dropped) and loads
    static void removedFastQuadsKeyIsKept() {
        java.util.Properties p = new java.util.Properties();
        p.setProperty("vboFastQuads", "true");
        String t = Settings.render(p);
        assert !t.contains("vboFastQuads") : t;
        SelfTest.load("enabled=true\nvboFastQuads=true\n");
        GpuPatches.init();
        SelfTest.load("enabled=true\n");
        GpuPatches.init();
        assert !BatchSize.guard.on;   // UploadSizer is on by default since 2026-12-18 (vboSizeClasses=orphan): not this test's concern
    }

    // ---- Tasks 8-9: bakeNoSync cores and hooks ----

    static void namePoolHandsOutDriverNames() {
        NoSync.NamePool p = new NoSync.NamePool();
        assert p.take() == -1 && p.low();
        for (int i = 1; i <= 64; i++) p.add(i);
        p.add(65); p.add(0); p.add(-3);                                           // full, or not a name: ignored
        assert p.size() == 64 && !p.low() && p.take() == 64;
        for (int i = 0; i < 48; i++) p.take();
        assert p.low() && p.size() == 15;
    }

    static void shapeMemoNeverRemembersIncomplete() {
        NoSync.ShapeMemo m = new NoSync.ShapeMemo();
        long k = NoSync.ShapeMemo.key(1024, 512, true, 1024, 512, false), k2 = NoSync.ShapeMemo.key(1024, 512, false, 0, 0, true);
        assert k != k2 && k >= 0 && !m.complete(k);
        m.remember(k, 0x8CD6); assert !m.complete(k);                             // INCOMPLETE_ATTACHMENT is never remembered
        m.remember(k, 0x8CD5); assert m.complete(k) && !m.complete(k2);
        assert NoSync.ShapeMemo.key(70000, 1, false, 0, 0, false) == -1;
        m.remember(-1, 0x8CD5); assert !m.complete(-1);
        m.enter(k); m.enter(k2); assert m.current == k; m.exit(); m.exit(); m.exit(); assert m.current == -1 && m.depth == 0;
        // the key is never negative at the field limits, and each field and boolean changes it
        long big = NoSync.ShapeMemo.key(65535, 65535, true, 32767, 32767, true);
        assert big >= 0 && big != NoSync.ShapeMemo.key(65535, 65535, true, 32767, 32767, false) && big != NoSync.ShapeMemo.key(65535, 65534, true, 32767, 32767, true);
        assert NoSync.ShapeMemo.key(1, 1, true, 32768, 1, false) == -1 && NoSync.ShapeMemo.key(1, 1, true, 0, 0, false) == -1;
        assert NoSync.ShapeMemo.key(1, 1, false, 7, 7, false) == NoSync.ShapeMemo.key(1, 1, false, 0, 0, false);
        m.remember(k, 0x8CD5); m.forget(k); assert !m.complete(k);
    }

    static void uniformCacheDropsRelinkedProgram() {
        NoSync.UniformCache c = new NoSync.UniformCache();
        assert c.get(5, "WOffset") == NoSync.UniformCache.MISS;
        c.put(5, "WOffset", 3); c.put(5, new StringBuilder("WViewport"), -1); c.put(6, "WOffset", 9);
        assert c.get(5, "WOffset") == 3 && c.get(5, "WViewport") == -1 && c.get(6, new StringBuilder("WOffset")) == 9;
        c.drop(5);
        assert c.get(5, "WOffset") == NoSync.UniformCache.MISS && c.get(6, "WOffset") == 9 && c.get(6, null) == NoSync.UniformCache.MISS;
    }

    static void programRecordUnknownPassesThrough() {
        NoSync.ProgramRecord r = new NoSync.ProgramRecord();
        assert r.answer(0x8B8D) == NoSync.UniformCache.MISS;
        r.used(0); assert r.answer(0x8B8D) == 0;
        r.used(42); assert r.answer(0x8B8D) == 42 && r.answer(0x0BA2) == NoSync.UniformCache.MISS;   // other pnames: ask the driver
        r.forget(); assert r.answer(0x8B8D) == NoSync.UniformCache.MISS;
        r.used(7); r.used(-1); assert r.answer(0x8B8D) == NoSync.UniformCache.MISS;                  // not a program: the record is lost
    }

    static final class FakeNoSyncDriver implements NoSync.Driver {
        int integerVal, uniformVal, statusVal;
        int[] viewportVal = new int[4];
        public int integer(int pname) { return integerVal; }
        public int uniform(int program, CharSequence name) { return uniformVal; }
        public int status() { return statusVal; }
        public void viewport(int[] out) { System.arraycopy(viewportVal, 0, out, 0, 4); }
    }

    static void programRecordDistrustsRejectedUse() {
        NoSync.resetForTest(); NoSync.guard.on = true;
        Thread was = PresentLog.renderThread; PresentLog.renderThread = Thread.currentThread();
        try {
            FakeNoSyncDriver d = new FakeNoSyncDriver();
            NoSync.driver = d;
            d.integerVal = 4; NoSync.onUseProgram(4);                       // accepted: the record keeps it
            assert NoSync.programs.answer(0x8B8D) == 4;
            NoSync.onUseProgram(9);                                          // the driver kept 4: 9 was rejected, the record is lost
            assert NoSync.programs.answer(0x8B8D) == NoSync.UniformCache.MISS;
            d.integerVal = 9; NoSync.onUseProgram(9);                        // a later accepted use is a record again
            assert NoSync.programs.answer(0x8B8D) == 9;
            NoSync.onProgramGone(9);                                         // relinked or deleted while current: forgotten
            assert NoSync.programs.answer(0x8B8D) == NoSync.UniformCache.MISS;
        } finally { PresentLog.renderThread = was; NoSync.resetForTest(); }
    }

    static void checkCounterCadence() {
        NoSync.CheckCounter c = new NoSync.CheckCounter();
        int due = 0; for (int i = 0; i < 1024; i++) if (c.due()) due++;
        assert due == 4;
        int logged = 0; for (int i = 0; i < 9; i++) if (c.log()) logged++;
        assert logged == 5 && c.mismatches == 9;
    }

    static void noSyncShimsAnswerFromRecords() {
        NoSync.resetForTest(); NoSync.guard.on = true;
        Thread was = PresentLog.renderThread; PresentLog.renderThread = Thread.currentThread();
        try {
            NoSync.textures.add(77);
            assert NoSync.onGenTexture() && NoSync.onGenTextureExit(0) == 77 && NoSync.namesPooled == 1;
            assert !NoSync.onGenTexture() && NoSync.onGenTextureExit(5) == 5;          // empty pool: the driver's name
            NoSync.framebuffers.add(31); NoSync.renderbuffers.add(41);
            assert NoSync.onGenFramebuffer() && NoSync.onGenFramebufferExit(0) == 31;
            assert NoSync.onGenRenderbuffer() && NoSync.onGenRenderbufferExit(0) == 41 && NoSync.namesPooled == 3;
            FakeNoSyncDriver d = new FakeNoSyncDriver(); d.integerVal = 12; NoSync.driver = d;
            NoSync.onUseProgram(12);
            assert NoSync.onGetInteger(0x8B8D) && NoSync.onGetIntegerExit(0x8B8D, 0) == 12;
            assert !NoSync.onGetInteger(0x0BA2) && NoSync.onGetIntegerExit(0x0BA2, 9) == 9;
            assert !NoSync.onUniform(12, "WOffset") && NoSync.onUniformExit(12, "WOffset", 4) == 4;
            assert NoSync.onUniform(12, "WOffset") && NoSync.onUniformExit(12, "WOffset", 0) == 4;
            NoSync.onProgramGone(12);
            assert !NoSync.onUniform(12, "WOffset");
            NoSync.onUniformExit(12, "WOffset", 8);
            assert NoSync.uniformsAnswered == 1 && NoSync.programAnswered == 1 && NoSync.asked == 2;
        } finally { PresentLog.renderThread = was; NoSync.resetForTest(); }
    }

    static void fboStatusOnlyInsideInit() {
        NoSync.resetForTest(); NoSync.guard.on = true;
        Thread was = PresentLog.renderThread; PresentLog.renderThread = Thread.currentThread();
        try {
            assert !NoSync.onFboStatus() && NoSync.onFboStatusExit(0x8CD5) == 0x8CD5;   // outside initInternal: asked, not remembered
            long k = NoSync.ShapeMemo.key(256, 256, false, 0, 0, true);
            NoSync.shapes.enter(k);
            assert !NoSync.onFboStatus() && NoSync.onFboStatusExit(0x8CD5) == 0x8CD5;   // first of its shape: asked, remembered
            NoSync.shapes.exit();
            NoSync.shapes.enter(k);
            assert NoSync.onFboStatus() && NoSync.onFboStatusExit(0) == 0x8CD5 && NoSync.fboAnswered == 1;
            NoSync.shapes.exit();
            NoSync.shapes.enter(k);                                                               // an incomplete answer is passed on and never stored
            long k2 = NoSync.ShapeMemo.key(512, 512, false, 0, 0, true);
            NoSync.shapes.exit(); NoSync.shapes.enter(k2);
            assert !NoSync.onFboStatus() && NoSync.onFboStatusExit(0x8CD6) == 0x8CD6;
            assert !NoSync.onFboStatus();
            NoSync.shapes.exit();
        } finally { PresentLog.renderThread = was; NoSync.resetForTest(); }
    }

    static void noSyncOffOrOtherThreadAsks() throws Exception {
        NoSync.resetForTest();
        NoSync.textures.add(77); NoSync.programs.used(3);
        assert !NoSync.onGenTexture() && !NoSync.onGetInteger(0x8B8D) && NoSync.onGetIntegerExit(0x8B8D, 5) == 5;
        Thread was = PresentLog.renderThread;
        try {
            NoSync.guard.on = true; PresentLog.renderThread = null;
            assert !NoSync.onGenTexture() && !NoSync.onGetInteger(0x8B8D) && NoSync.textures.size() == 1;
            PresentLog.renderThread = Thread.currentThread();
            assert NoSync.onGetInteger(0x8B8D);
            int[] got = {-2};
            Thread other = new Thread(() -> {
                got[0] = NoSync.onGetIntegerExit(0x8B8D, 5);
                if (NoSync.onGenTexture() || NoSync.onGetInteger(0x8B8D)) got[0] = -3;
            });
            other.start(); other.join(5000);
            assert got[0] == 5 && NoSync.textures.size() == 1;
            assert NoSync.onGetIntegerExit(0x8B8D, 0) == 3;
        } finally { PresentLog.renderThread = was; NoSync.resetForTest(); }
    }

    static void bakeNoSyncCheckLogsMismatch() {
        NoSync.resetForTest(); NoSync.guard.on = true; NoSync.check = true;
        FakeNoSyncDriver d = new FakeNoSyncDriver(); d.integerVal = 99;
        NoSync.driver = d;
        Thread was = PresentLog.renderThread; PresentLog.renderThread = Thread.currentThread();
        try {
            NoSync.programs.used(12);
            for (int i = 0; i < 256; i++) { NoSync.onGetInteger(0x8B8D); NoSync.onGetIntegerExit(0x8B8D, 0); }
            assert NoSync.checker.mismatches == 1 && NoSync.programs.current == 99;
            for (int i = 0; i < 256; i++) { NoSync.onGetInteger(0x8B8D); NoSync.onGetIntegerExit(0x8B8D, 0); }
            assert NoSync.checker.mismatches == 1;
        } finally { PresentLog.renderThread = was; NoSync.resetForTest(); }
    }

    static void bakeNoSyncCheckCorrectsUniformAndStatus() {
        NoSync.resetForTest(); NoSync.guard.on = true; NoSync.check = true;
        FakeNoSyncDriver d = new FakeNoSyncDriver(); d.uniformVal = 6; d.statusVal = 0x8CD6;
        NoSync.driver = d;
        Thread was = PresentLog.renderThread; PresentLog.renderThread = Thread.currentThread();
        try {
            NoSync.uniforms.put(3, "WOffset", 4);
            for (int i = 0; i < 255; i++) NoSync.checker.due();
            assert NoSync.onUniform(3, "WOffset") && NoSync.onUniformExit(3, "WOffset", 0) == 6;
            assert NoSync.uniforms.get(3, "WOffset") == 6 && NoSync.checker.mismatches == 1;
            long k = NoSync.ShapeMemo.key(64, 64, false, 0, 0, false);
            NoSync.shapes.remember(k, 0x8CD5); NoSync.shapes.enter(k);
            for (int i = 0; i < 255; i++) NoSync.checker.due();
            assert NoSync.onFboStatus() && NoSync.onFboStatusExit(0) == 0x8CD6;
            assert !NoSync.shapes.complete(k) && NoSync.checker.mismatches == 2;
            NoSync.shapes.exit();
        } finally { PresentLog.renderThread = was; NoSync.resetForTest(); }
    }

    static void stateOn() { NoSync.resetForTest(); NoSync.guard.on = true; NoSync.stateGuard.on = true; }

    static void stateRecordAnswersBindingsAndViewport() {
        stateOn();
        Thread was = PresentLog.renderThread; PresentLog.renderThread = Thread.currentThread();
        try {
            assert !NoSync.onGetInteger(NoSync.StateRecord.DRAW_BINDING);
            int[] v = new int[4];
            assert !NoSync.onGetIntegerv(NoSync.StateRecord.VIEWPORT, v);
            NoSync.onBindFramebuffer(NoSync.StateRecord.FRAMEBUFFER, 7);
            NoSync.onViewport(1, 2, 640, 480);
            assert NoSync.onGetInteger(NoSync.StateRecord.DRAW_BINDING) && NoSync.onGetIntegerExit(NoSync.StateRecord.DRAW_BINDING, 0) == 7;
            assert NoSync.onGetInteger(NoSync.StateRecord.READ_BINDING) && NoSync.onGetIntegerExit(NoSync.StateRecord.READ_BINDING, 0) == 7;
            assert NoSync.onGetIntegerv(NoSync.StateRecord.VIEWPORT, v) && java.util.Arrays.equals(v, new int[] {1, 2, 640, 480});
            assert !NoSync.onGetIntegerv(0x0BA3, v);
            assert !NoSync.onGetIntegerv(NoSync.StateRecord.VIEWPORT, new int[2]);
            assert NoSync.stateAnswered == 3;
        } finally { PresentLog.renderThread = was; NoSync.resetForTest(); }
    }

    static void stateRecordFollowsTargetsAndDeletes() {
        stateOn();
        Thread was = PresentLog.renderThread; PresentLog.renderThread = Thread.currentThread();
        try {
            NoSync.onBindFramebuffer(NoSync.StateRecord.FRAMEBUFFER, 5);
            NoSync.onBindFramebuffer(NoSync.StateRecord.DRAW, 9);
            assert NoSync.state.draw == 9 && NoSync.state.read == 5;
            NoSync.onBindFramebuffer(NoSync.StateRecord.READ, 0);
            assert NoSync.state.draw == 9 && NoSync.state.read == 0;
            NoSync.onBindFramebuffer(0x1234, 3);
            assert NoSync.state.draw == NoSync.StateRecord.UNKNOWN && NoSync.state.read == NoSync.StateRecord.UNKNOWN;
            NoSync.onBindFramebuffer(NoSync.StateRecord.FRAMEBUFFER, 4);
            NoSync.onDeleteFramebuffers();
            assert !NoSync.onGetInteger(NoSync.StateRecord.DRAW_BINDING);
            NoSync.onViewport(0, 0, 8, 8);
            NoSync.onDeleteFramebuffers();
            assert NoSync.state.viewportKnown;
            NoSync.onBindFramebuffer(NoSync.StateRecord.FRAMEBUFFER, -1);
            assert NoSync.state.draw == NoSync.StateRecord.UNKNOWN;
        } finally { PresentLog.renderThread = was; NoSync.resetForTest(); }
    }

    static void stateCheckCorrectsViewportAndBinding() {
        stateOn(); NoSync.check = true;
        FakeNoSyncDriver d = new FakeNoSyncDriver();
        d.viewportVal = new int[] {9, 9, 9, 9};
        d.integerVal = 11;
        NoSync.driver = d;
        Thread was = PresentLog.renderThread; PresentLog.renderThread = Thread.currentThread();
        try {
            NoSync.onViewport(0, 0, 100, 100);
            int[] v = new int[4];
            for (int i = 0; i < 255; i++) NoSync.checker.due();
            assert NoSync.onGetIntegerv(NoSync.StateRecord.VIEWPORT, v) && java.util.Arrays.equals(v, new int[] {9, 9, 9, 9});
            assert NoSync.state.viewport[2] == 9 && NoSync.checker.mismatches == 1;
            NoSync.onBindFramebuffer(NoSync.StateRecord.FRAMEBUFFER, 2);
            for (int i = 0; i < 255; i++) NoSync.checker.due();
            assert NoSync.onGetInteger(NoSync.StateRecord.DRAW_BINDING) && NoSync.onGetIntegerExit(NoSync.StateRecord.DRAW_BINDING, 0) == 11;
            assert NoSync.state.draw == 11 && NoSync.checker.mismatches == 2;
        } finally { PresentLog.renderThread = was; NoSync.resetForTest(); }
    }

    static void stateOffOrNeedsNoSyncTouchesNothing() {
        NoSync.resetForTest();
        Thread was = PresentLog.renderThread; PresentLog.renderThread = Thread.currentThread();
        try {
            NoSync.onBindFramebuffer(NoSync.StateRecord.FRAMEBUFFER, 5); NoSync.onViewport(1, 1, 1, 1);
            assert NoSync.state.draw == NoSync.StateRecord.UNKNOWN && !NoSync.state.viewportKnown;
            NoSync.stateGuard.on = true;
            NoSync.onBindFramebuffer(NoSync.StateRecord.FRAMEBUFFER, 5); NoSync.onViewport(1, 1, 1, 1);
            assert NoSync.state.draw == NoSync.StateRecord.UNKNOWN && !NoSync.state.viewportKnown;
            assert !NoSync.onGetIntegerv(NoSync.StateRecord.VIEWPORT, new int[4]);
            NoSync.guard.on = true;
            Thread other = new Thread(() -> NoSync.onBindFramebuffer(NoSync.StateRecord.FRAMEBUFFER, 8));
            other.start(); try { other.join(5000); } catch (InterruptedException e) { throw new AssertionError(e); }
            assert NoSync.state.draw == NoSync.StateRecord.UNKNOWN;
            SelfTest.load("enabled=true\nbakeNoSyncState=true\n");
            NoSync.init();
            assert !NoSync.stateGuard.on;
            SelfTest.load("enabled=true\nbakeNoSync=true\nbakeNoSyncState=true\n");
            NoSync.init();
            assert NoSync.guard.on && NoSync.stateGuard.on;
        } finally { PresentLog.renderThread = was; NoSync.resetForTest(); }
    }

    static void noSyncStalePendingIsNotTaken() {
        NoSync.resetForTest(); NoSync.guard.on = true;
        Thread was = PresentLog.renderThread; PresentLog.renderThread = Thread.currentThread();
        try {
            NoSync.textures.add(77);
            assert NoSync.onGenTexture();
            assert NoSync.onGetIntegerExit(0x8B8D, 5) == 5 && NoSync.onUniformExit(1, "x", 2) == 2 && NoSync.onFboStatusExit(7) == 7;
            assert NoSync.onGenTextureExit(0) == 77;
        } finally { PresentLog.renderThread = was; NoSync.resetForTest(); }
    }

    static void noSyncInitReadsKeys() {
        NoSync.resetForTest();
        try {
            SelfTest.load("enabled=true\nbakeNoSync=true\nbakeNoSyncCheck=true\n");
            NoSync.init();
            assert NoSync.guard.on && NoSync.check != SelfTest.lean;   // the check is developer code
            SelfTest.load("enabled=true\nbakeNoSyncCheck=true\n");
            NoSync.init();
            assert !NoSync.guard.on && !NoSync.check;
        } finally { NoSync.resetForTest(); SelfTest.load("enabled=true\n"); }
    }

    static void noSyncHoldersTargetStock() throws Exception {
        java.util.Map<String, String> want = java.util.Map.ofEntries(
            java.util.Map.entry("GenTextures", "org.lwjgl.opengl.GL11.glGenTextures"),
            java.util.Map.entry("GetInteger", "org.lwjgl.opengl.GL11.glGetInteger"),
            java.util.Map.entry("UseProgram", "org.lwjgl.opengl.GL20.glUseProgram"),
            java.util.Map.entry("LinkProgram", "org.lwjgl.opengl.GL20.glLinkProgram"),
            java.util.Map.entry("DeleteProgram", "org.lwjgl.opengl.GL20.glDeleteProgram"),
            java.util.Map.entry("UniformLocation", "org.lwjgl.opengl.GL20.glGetUniformLocation"),
            java.util.Map.entry("GenFramebuffers", "zombie.core.textures.GLFramebufferObject30.glGenFramebuffers"),
            java.util.Map.entry("GenRenderbuffers", "zombie.core.textures.GLFramebufferObject30.glGenRenderbuffers"),
            java.util.Map.entry("FboStatus", "zombie.core.textures.GLFramebufferObject30.glCheckFramebufferStatus"),
            java.util.Map.entry("FboInit", "zombie.core.textures.TextureFBO.initInternal"));
        for (java.util.Map.Entry<String, String> e : want.entrySet()) {
            Class<?> c = null;
            for (Class<?> x : GpuPatches.class.getDeclaredClasses()) if (x.getSimpleName().equals(e.getKey())) c = x;
            if (c == null) for (Class<?> x : GlPatches.class.getDeclaredClasses()) if (x.getSimpleName().equals(e.getKey())) c = x;
            assert c != null : e.getKey();
            me.zed_0xff.zombie_buddy.Patch p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            assert (p.className() + "." + p.methodName()).equals(e.getValue()) : e.getKey();
        }
        assert GpuPatches.GenTextures.class.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class).strictMatch();
        // the hooked descriptors exist in the jar: the ()I name getters, the (int, CharSequence) lookup, the (I)I query and (I)V program calls
        assert org.lwjgl.opengl.GL11.class.getMethod("glGenTextures").getReturnType() == int.class;
        assert org.lwjgl.opengl.GL11.class.getMethod("glGetInteger", int.class).getReturnType() == int.class;
        assert org.lwjgl.opengl.GL20.class.getMethod("glGetUniformLocation", int.class, CharSequence.class).getReturnType() == int.class;
        for (String m : new String[] {"glUseProgram", "glLinkProgram", "glDeleteProgram"})
            assert org.lwjgl.opengl.GL20.class.getMethod(m, int.class).getReturnType() == void.class : m;
        for (String m : new String[] {"glGenFramebuffers", "glGenRenderbuffers"})
            assert zombie.core.textures.GLFramebufferObject30.class.getMethod(m).getReturnType() == int.class : m;
        assert zombie.core.textures.GLFramebufferObject30.class.getMethod("glCheckFramebufferStatus", int.class).getReturnType() == int.class;
        java.lang.reflect.Method init = zombie.core.textures.TextureFBO.class.getDeclaredMethod("initInternal",
            zombie.interfaces.ITexture.class, zombie.interfaces.ITexture.class, boolean.class);
        assert java.lang.reflect.Modifier.isPrivate(init.getModifiers());
    }

    // ---- Task 10: GPU frame time ----

    static final class FakeQueries implements GpuTimer.Queries {
        final java.util.Map<Integer, Long> v = new java.util.HashMap<>();
        final java.util.Set<Integer> ready = new java.util.HashSet<>();
        long clock;
        boolean capable = true;
        public boolean capable() { return capable; }
        public void stamp(int id) { v.put(id, clock); }
        public boolean available(int id) { return ready.contains(id); }
        public long value(int id) { return v.get(id); }
        int next = 10;   // fresh names every time, as the driver hands them out
        public int[] gen(int n) { int[] a = new int[n]; for (int i = 0; i < n; i++) a[i] = next++; return a; }
    }

    static final long MS = 1_000_000L;

    /** One frame with stamps at the given ms (top, afterBake or -1, beforeUi or -1, swap), then three more frames so it becomes readable. */
    static FakeQueries oneFrame(long top, long bake, long ui, long swap) {
        GpuTimer.resetForTest(); FakeQueries q = new FakeQueries(); GpuTimer.q = q; GpuTimer.guard.on = true; GpuTimer.segmentsOn = true;
        q.clock = top * MS; GpuTimer.frameBegin();
        if (bake >= 0) { q.clock = bake * MS; GpuTimer.mark(GpuTimer.AFTER_BAKE); }
        if (ui >= 0) { q.clock = ui * MS; GpuTimer.mark(GpuTimer.BEFORE_UI); }
        q.clock = swap * MS; GpuTimer.frameEnd();
        for (int f = 1; f < 3; f++) { q.clock = (swap + f * 10) * MS; GpuTimer.frameBegin(); GpuTimer.frameEnd(); }
        q.ready.addAll(q.v.keySet());
        q.clock = 100 * MS; GpuTimer.frameBegin();   // frame 3 reads frame 0
        return q;
    }

    static void segments() {
        oneFrame(0, 2, 5, 9);
        double[] s = GpuTimer.lastSegmentsMs();
        assert s[0] == 2 && s[1] == 3 && s[2] == 4 && GpuTimer.lastSpanMs() == 9 : java.util.Arrays.toString(s) + " " + GpuTimer.lastSpanMs();
        assert GpuTimer.lastGpuMs == 9;   // the pair is untouched
        GpuTimer.resetForTest();
    }

    static void segmentMissing() {
        oneFrame(0, -1, 5, 9);
        double[] s = GpuTimer.lastSegmentsMs();
        assert Double.isNaN(s[0]) && Double.isNaN(s[1]) && s[2] == 4 && GpuTimer.lastSpanMs() == 9 : java.util.Arrays.toString(s);
        GpuTimer.resetForTest();
    }

    static void notReadyCounts() {
        FakeQueries q = oneFrame(0, 2, 5, 9);   // read once
        double[] before = GpuTimer.lastSegmentsMs();
        long u = GpuTimer.unavailable();
        q.ready.clear();   // frame 1 is next to be read and the driver is not done
        GpuTimer.frameEnd(); q.clock = 300 * MS; GpuTimer.frameBegin();
        assert GpuTimer.unavailable() == u + 1 && java.util.Arrays.equals(GpuTimer.lastSegmentsMs(), before) : GpuTimer.unavailable() + " " + u;
        GpuTimer.resetForTest();
    }

    static void gpuTimerReadsThreeFramesLate() {
        GpuTimer.resetForTest(); FakeQueries q = new FakeQueries(); GpuTimer.q = q; GpuTimer.guard.on = true;
        for (int f = 0; f < 3; f++) { q.clock = f * 10_000_000L; GpuTimer.frameBegin(); q.clock += 4_000_000L; GpuTimer.frameEnd(); }
        assert GpuTimer.lastGpuMs == -1;                                          // nothing readable before frame 3
        q.ready.addAll(q.v.keySet());
        q.clock = 30_000_000L; GpuTimer.frameBegin();
        assert Math.abs(GpuTimer.lastGpuMs - 4.0) < 1e-9;                          // frame 0's begin-to-end
        assert GpuTimer.samples == 1 && GpuTimer.skipped == 0;
        assert GpuTimer.slot(5) == 1 && GpuTimer.slot(4) == 0 && GpuTimer.readable(5) == 2 && GpuTimer.readable(2) < 0;
        GpuTimer.resetForTest();
    }

    static void gpuTimerSkipsUnavailable() {
        GpuTimer.resetForTest(); FakeQueries q = new FakeQueries(); GpuTimer.q = q; GpuTimer.guard.on = true;
        for (int f = 0; f < 6; f++) { GpuTimer.frameBegin(); GpuTimer.frameEnd(); }  // never available: never waits, never reads
        assert GpuTimer.lastGpuMs == -1 && GpuTimer.skipped >= 3;
        // the end of a pair that was not ready is not read later either (its slot was cleared), a later ready pair is
        q.ready.addAll(q.v.keySet());
        for (int f = 0; f < 4; f++) { GpuTimer.frameBegin(); GpuTimer.frameEnd(); q.ready.addAll(q.v.keySet()); }
        assert GpuTimer.lastGpuMs >= 0 && GpuTimer.samples >= 1;
        GpuTimer.resetForTest();
    }

    static void gpuLoadFeedsBudget() {
        GpuTimer.resetForTest();
        assert GpuTimer.loadMs(5.0) == 5.0;
        GpuTimer.guard.on = true; GpuTimer.bakeMode = true; GpuTimer.lastGpuMs = 12.5;
        assert GpuTimer.loadMs(5.0) == 12.5 && GpuTimer.loadMs(20.0) == 20.0;
        assert BakeHold.adaptive(8, 8, 2, GpuTimer.loadMs(5.0), 1000.0 / 120, new int[1], 0) == 4;   // a GPU-bound frame halves the bake budget
        GpuTimer.guard.on = false;
        assert GpuTimer.loadMs(5.0) == 5.0;                                        // key off: the game thread's step alone
        GpuTimer.resetForTest();
    }

    static void gpuTimerIncompleteAndNotCapable() {
        GpuTimer.resetForTest(); FakeQueries q = new FakeQueries(); GpuTimer.q = q; GpuTimer.guard.on = true;
        // frame 0 never ended (a second frame start replaces it); frames 1 and 2 complete and ready
        GpuTimer.frameBegin(); GpuTimer.frameBegin(); GpuTimer.frameEnd();
        GpuTimer.frameBegin(); GpuTimer.frameEnd();
        q.ready.addAll(q.v.keySet());
        GpuTimer.frameBegin();                                                     // frame 3 reads frame 0: incomplete, skipped
        assert GpuTimer.lastGpuMs == -1 && GpuTimer.skipped == 1;
        GpuTimer.frameEnd(); GpuTimer.frameEnd();                                  // a stray end does nothing
        GpuTimer.resetForTest();
        FakeQueries none = new FakeQueries(); none.capable = false; GpuTimer.q = none; GpuTimer.guard.on = true;
        GpuTimer.frameBegin();
        assert !GpuTimer.guard.on && none.v.isEmpty();                              // no timer queries on this driver: off, nothing stamped
        GpuTimer.frameEnd();
        GpuTimer.resetForTest();
    }

    static void gpuTimerShimsGateOnThreadAndKey() throws Exception {
        GpuTimer.resetForTest(); FakeQueries q = new FakeQueries(); GpuTimer.q = q;
        GpuPatches.onRenderFrameStart(); GpuPatches.onSwapBegin();               // key off
        assert q.v.isEmpty();
        GpuTimer.guard.on = true;
        Thread was = PresentLog.renderThread;
        try {
            PresentLog.renderThread = null;
            GpuPatches.onRenderFrameStart();
            assert q.v.isEmpty();                                                   // before the first swap there is no render thread
            PresentLog.renderThread = new Thread(() -> { });
            GpuPatches.onRenderFrameStart();
            assert q.v.isEmpty();                                                   // another thread passes through
            PresentLog.renderThread = Thread.currentThread();
            GpuPatches.onRenderFrameStart();
            assert q.v.size() == 1;
            GpuPatches.onSwapBegin();
            assert q.v.size() == 2;
            GpuTimer.q = new GpuTimer.Queries() {                                    // a throwing driver counts into the guard, never into the game
                public boolean capable() { throw new IllegalStateException("x"); }
                public void stamp(int id) { }
                public boolean available(int id) { return false; }
                public long value(int id) { return 0; }
                public int[] gen(int n) { return null; }
            };
            GpuTimer.resetForTestKeepQueries();
            GpuTimer.guard.on = true;
            for (int i = 0; i < 6; i++) GpuPatches.onRenderFrameStart();
            assert !GpuTimer.guard.on;
        } finally {
            PresentLog.renderThread = was; GpuTimer.resetForTest();
        }
    }

    static void bakeLoadSeesRenderThread() {
        GpuTimer.resetForTest();
        GpuTimer.renderEnd(5_000_000);                                             // no acquire yet: no sample
        assert GpuTimer.lastRenderMs == -1;
        GpuTimer.renderMode = true;
        GpuTimer.renderBegin(1_000_000);
        GpuTimer.renderEnd(13_000_000);
        assert GpuTimer.loadMs(5.0) == 12.0 && GpuTimer.loadMs(20.0) == 20.0;
        GpuTimer.renderEnd(99_000_000);                                            // a swap without a new frame keeps the last sample
        assert GpuTimer.lastRenderMs == 12.0;
        GpuTimer.guard.on = true; GpuTimer.bakeMode = true; GpuTimer.lastGpuMs = 15.0;
        assert GpuTimer.loadMs(5.0) == 15.0;                                       // the largest of the three, not their sum
        GpuTimer.renderMode = false;
        assert GpuTimer.loadMs(5.0) == 15.0;
        GpuTimer.resetForTest();
        assert GpuTimer.loadMs(5.0) == 5.0 && GpuTimer.lastRenderMs == -1 && !GpuTimer.renderMode;
    }

    static void bakeSpanIsTimed() {
        GpuTimer.resetForTest(); BakePrice.reset();
        FakeQueries q = new FakeQueries(); GpuTimer.q = q; GpuTimer.guard.on = true; GpuTimer.priced = true; GpuTimer.segmentsOn = true;
        try {
            q.clock = 0; GpuTimer.frameBegin();
            q.clock = 2 * MS; GpuTimer.bakeBegin();
            q.clock = 3 * MS; GpuTimer.bakeEnd(); GpuTimer.bakeBegin();           // the second bake does not move the start
            q.clock = 5 * MS; GpuTimer.bakeEnd();
            q.clock = 9 * MS; GpuTimer.frameEnd();
            GpuTimer.frameBegin(); GpuTimer.frameEnd();                           // frame 1: no bake
            GpuTimer.frameBegin(); GpuTimer.frameEnd();
            q.ready.addAll(q.v.keySet());
            BakePrice.baked(1000); BakePrice.frame();
            GpuTimer.frameBegin();                                                // reads frame 0
            assert GpuTimer.lastBakeGpuMs == 3.0 : GpuTimer.lastBakeGpuMs;
            assert BakePrice.cost(1000) == 3000;
            assert GpuTimer.lastSegmentsMs()[0] == 5.0;                           // telemetry's bake segment is stamped at last
            GpuTimer.frameEnd(); GpuTimer.frameBegin();                           // reads frame 1: no bake, no sample
            assert BakePrice.cost(1000) == 3000;
        } finally { GpuTimer.resetForTest(); BakePrice.reset(); }
    }

    static void bakeFencePacing() {
        java.util.Set<Long> live = new java.util.HashSet<>(), signalled = new java.util.HashSet<>();
        long[] next = {1};
        boolean guardWas = BakeFence.guard.on;
        BakeFence.guard.on = true;   // swapStart answers nothing while its guard is off (Arch Task 8)
        BakeFence.Sync was = BakeFence.gl;
        BakeFence.gl = new BakeFence.Sync() {
            public long fence() { live.add(next[0]); return next[0]++; }
            public boolean signalled(long f) { assert live.contains(f); return signalled.contains(f); }
            public void delete(long f) { assert live.remove(f); }
        };
        try {
            BakeFence.reset();
            BakeFence.swapStart();                                                 // nothing baked: no sample
            assert BakeFence.take() == 0 && live.isEmpty();
            BakeFence.bakeDone(); BakeFence.bakeDone();                            // one fence per frame: the last bake's
            assert live.equals(java.util.Set.of(2L));
            BakeFence.swapStart();                                                 // this frame's fence is judged at the next swap
            assert BakeFence.take() == 0 && live.equals(java.util.Set.of(2L));
            signalled.add(2L); BakeFence.swapStart();
            assert BakeFence.take() == 1 && BakeFence.take() == 0 && live.isEmpty();
            BakeFence.bakeDone(); BakeFence.swapStart(); BakeFence.swapStart();    // never signalled: late
            assert live.isEmpty();
            BakeFence.bakeDone(); BakeFence.swapStart(); signalled.add(next[0] - 1); BakeFence.swapStart();
            assert BakeFence.take() == -1 && BakeFence.take() == 0;                // a late frame is not hidden by a later good one
        } finally { BakeFence.gl = was; BakeFence.guard.on = guardWas; BakeFence.reset(); }
        int[] calm = new int[1];
        assert BakeHold.paced(8, 8, 2, -1, 16.67, calm, 0) == 4;
        int b = 4;
        for (int i = 0; i < 3; i++) assert (b = BakeHold.paced(b, 8, 2, 1, 16.67, calm, 0)) == 4;
        assert BakeHold.paced(4, 8, 2, 0, 16.67, calm, 0) == 4;                    // no bakes: budget and count both stay
        assert BakeHold.paced(4, 8, 2, 1, 16.67, calm, 0) == 5;
        assert BakeHold.paced(4, 8, 2, -1, 0, calm, 0) == 8;                       // no frame cap: the maximum, as without the fence
    }

    static void gpuTimerInitNeedsAdaptive() {
        try {
            SelfTest.load("enabled=true\nbakeBudgetGpu=true\nbakeBudgetAdaptive=false\nwindSwayAutoTreeDetail=false\n");
            GpuTimer.init();
            assert !GpuTimer.guard.on;
            SelfTest.load("enabled=true\nbakeBudgetGpu=true\nbakeBudgetAdaptive=true\nwindSwayAutoTreeDetail=false\n");
            GpuTimer.init();
            assert GpuTimer.guard.on;
        } finally {
            SelfTest.load("enabled=true\n");
            GpuTimer.init(); GpuTimer.resetForTest();
        }
    }

    // ---- Task 11: gpuStats and the off-path check ----

    static void gpuStatsLineCountsTheMinute() {
        GpuStats.resetForTest(); UploadSizer.resetForTest(); SmartRelease.resetForTest();
        UploadSizer.guard.on = true; UploadSizer.uploads = 120; UploadSizer.bytes = 3L << 20; UploadSizer.reallocs = 2;
        String a = GpuStats.line(60_000);
        assert a.contains("uploads 120 (3.0 MiB, 2 storage changes") && a.contains("textures returned -") : a;
        assert a.startsWith("[PZButter] gpu: uploads") && a.contains("names pooled -; answers -; gpu -") : a;
        UploadSizer.uploads = 150;
        assert GpuStats.line(120_000).contains("uploads 30 (");
        GpuStats.resetForTest(); UploadSizer.resetForTest();
    }

    static void gpuStatsTickCadence() {
        GpuStats.resetForTest(); UploadSizer.resetForTest(); SmartRelease.resetForTest(); NoSync.resetForTest(); GpuTimer.resetForTest();
        java.util.List<String> got = new java.util.ArrayList<>();
        GpuStats.out = got::add; GpuStats.file = t -> { };
        try {
            SmartRelease.guard.on = true; SmartRelease.released = 5; SmartRelease.skipped = 1;
            NoSync.guard.on = true; NoSync.namesPooled = 64; NoSync.fboAnswered = 7; NoSync.uniformsAnswered = 9; NoSync.programAnswered = 11; NoSync.checker.mismatches = 2;
            GpuTimer.guard.on = true; GpuTimer.samples = 2; GpuTimer.sumMs = 9.0;
            GpuStats.tick(1_000);                                // the minute starts here; what happened before it is not in the line
            GpuStats.tick(30_000);
            assert got.isEmpty();
            SmartRelease.released = 8; NoSync.fboAnswered = 17; GpuTimer.samples = 4; GpuTimer.sumMs = 21.0;
            GpuStats.tick(61_000);
            assert got.size() == 1;
            String l = got.get(0);
            assert l.contains("textures returned 3 (0 already pooled; 0 in use, 0.0 MiB)")
                && l.contains("answers fbo 10 uniform 0 shader 0 (0 mismatches)") && l.contains("gpu 6.0 ms") : l;
            GpuStats.tick(100_000);
            assert got.size() == 1;                              // not before the next 60 s
        } finally { GpuStats.resetForTest(); UploadSizer.resetForTest(); SmartRelease.resetForTest(); NoSync.resetForTest(); GpuTimer.resetForTest(); }
    }

    static void gpuShimsOffTouchNothing() {
        UploadSizer.resetForTest(); SmartRelease.resetForTest(); BatchSize.resetForTest();
        NoSync.resetForTest(); GpuTimer.resetForTest(); if (!SelfTest.lean) GpuStats.resetForTest();
        assert !GpuPatches.onBufferData(null, null);
        GpuPatches.smartAfter(null, GpuPatches.smartBefore(null)); GpuPatches.onVboFormat(null);
        assert !NoSync.onGenTexture() && NoSync.onGenTextureExit(3) == 3 && !NoSync.onFboStatus() && NoSync.onFboStatusExit(1) == 1;
        assert !NoSync.onUniform(1, null) && !NoSync.onGetInteger(0x8B8D) && NoSync.onGetIntegerExit(0x8B8D, 4) == 4;
        NoSync.onFboInitEnter(null, null, false); NoSync.onFboInitExit(); NoSync.onUseProgram(1); NoSync.onProgramGone(1);
        GpuPatches.onRenderFrameStart(); GpuPatches.onSwapBegin(); GpuPatches.onSwapDone();
        assert UploadSizer.uploads == 0 && SmartRelease.released == 0 && NoSync.namesPooled == 0 && GpuTimer.lastGpuMs == -1;
        assert NoSync.programs.current == NoSync.ProgramRecord.UNKNOWN;
        assert (SelfTest.lean || !GpuStats.guard.on) && GpuTimer.samples == 0 && GpuTimer.skipped == 0;
    }

    static void gpuStatsInitReadsKey() {
        try {
            SelfTest.load("enabled=true\ngpuStats=true\n");
            GpuStats.init();
            assert GpuStats.guard.on;
            SelfTest.load("enabled=true\n");
            GpuStats.init();
            assert !GpuStats.guard.on;
        } finally { SelfTest.load("enabled=true\n"); GpuStats.init(); GpuStats.resetForTest(); }
    }

    // ---- uniformCache: 1f/1i uniforms already on the program skip their upload; a program bind clears it ----

    static void uniformCache() throws Exception {
        SelfTest.load("enabled=true\n");
        GlShadow.initUc();
        assert !GlShadow.ucGuard.on : "uniformCache defaults off";

        SelfTest.load("enabled=true\nuniformCache=true\n");
        GlShadow.initUc();
        assert GlShadow.ucGuard.on : "template turns the guard on";

        GlShadow.ucClear();
        assert !GlShadow.ucSame(7, 0.5f, true) : "first 1f uploads";
        GlShadow.ucThrough(7, 0.5f, true);
        assert GlShadow.ucSame(7, 0.5f, true) : "same 1f skips";
        assert !GlShadow.ucSame(7, 0.25f, true) : "a change uploads";
        assert !GlShadow.ucSame(7, 3, false) : "1i has its own entry";
        GlShadow.ucThrough(7, 3, false);
        assert GlShadow.ucSame(7, 3, false) : "same 1i skips";
        GlShadow.ucUse();
        assert !GlShadow.ucSame(7, 0.25f, true) : "a program bind clears the cache";
        // Overflow uniform location (>= 256) uses overflow map and is cleared on program bind
        assert !GlShadow.ucSame(300, 1.25f, true) : "overflow 1f uploads";
        GlShadow.ucThrough(300, 1.25f, true);
        assert GlShadow.ucSame(300, 1.25f, true) : "overflow 1f skips";
        assert !GlShadow.ucSame(300, 9, false) : "overflow 1i uploads";
        GlShadow.ucThrough(300, 9, false);
        assert GlShadow.ucSame(300, 9, false) : "overflow 1i skips";
        GlShadow.ucUse();
        assert !GlShadow.ucSame(300, 1.25f, true) && !GlShadow.ucSame(300, 9, false) : "overflow cleared on program bind";

        SelfTest.load("enabled=true\n");
        GlShadow.initUc();
        assert !GlShadow.ucGuard.on : "defaults restored";
    }

    // ---- texParamCache: texture filter params are re-sent only when they change for that texture ----

    static void texParamCache() throws Exception {
        SelfTest.load("enabled=true\n");
        GlShadow.initTc2();
        assert !GlShadow.tcGuard.on : "texParamCache defaults off";

        SelfTest.load("enabled=true\ntexParamCache=true\n");
        GlShadow.initTc2();
        assert GlShadow.tcGuard.on : "template turns the guard on";

        GlShadow.tcClearAll();
        GlShadow.tcBind(3553, 33);
        assert !GlShadow.onParam(3553, 10241, 9728) : "first param sends";
        assert GlShadow.tcParam(33, 3553, 10241, 9728) : "the same param for the same texture skips";
        assert !GlShadow.onParam(3553, 10241, 9729) : "a changed param sends";
        assert GlShadow.tcParam(33, 3553, 10241, 9729) : "recorded";
        GlShadow.tcBind(3553, 34);
        assert !GlShadow.onParam(3553, 10241, 9729) : "another texture sends its own";
        GlShadow.tcDeleted2(34);
        assert !GlShadow.tcParam(34, 3553, 10241, 9729) : "a deleted texture loses its params (fresh name reuse)";
        assert !GlShadow.onParam(3553, 10241, 9729) : "and it sends again";
        // Deleting one texture must not break open-addressed probes for surviving textures (backward-shift deletion)
        GlShadow.tcClearAll();
        for (int tex = 100; tex < 260; tex++) {
            GlShadow.tcBind(3553, tex);
            GlShadow.onParam(3553, 10241, 9728 + (tex & 1));
        }
        for (int tex = 100; tex < 260; tex += 2) GlShadow.tcDeleted2(tex);
        for (int tex = 100; tex < 260; tex++) {
            boolean want = (tex & 1) == 1;
            assert GlShadow.tcParam(tex, 3553, 10241, 9728 + (tex & 1)) == want : "tex " + tex + " want=" + want;
        }
        // C-376: TextureID frees names through glDeleteTextures(IntBuffer); a reused name kept its old params, its filter was
        // never set, and the new chunk texture drew stale or empty
        GlShadow.tcBind(3553, 35);
        GlShadow.onParam(3553, 10241, 9729);
        java.nio.IntBuffer freed = java.nio.IntBuffer.wrap(new int[] {7, 35});
        freed.position(1);
        GpuPatches.TcDelete.enter(new Object[] {freed});
        assert !GlShadow.tcParam(35, 3553, 10241, 9729) : "a name freed through the IntBuffer overload loses its params";
        assert freed.position() == 1 : "the caller's buffer is left as it was";
        // Viewpoint frees its occlusion textures through glDeleteTextures(int[]); the new one under the old name never got its
        // GL_TEXTURE_MAX_LEVEL, so "the occlusion's level 1 target is incomplete: 0x8cd6" switched Viewpoint off
        GlShadow.tcBind(3553, 36);
        GlShadow.onParam(3553, 33085, 4);
        GpuPatches.TcDelete.enter(new Object[] {new int[] {7, 36}});
        assert !GlShadow.tcParam(36, 3553, 33085, 4) : "a name freed through the int[] overload loses its params";
        GlShadow.tcBind(3553, 37);
        GlShadow.onParam(3553, 10241, 9729);
        GpuPatches.TcDelete.enter(new Object[] {37});
        assert !GlShadow.tcParam(37, 3553, 10241, 9729) : "a single freed name loses its params";

        // R18S-T8: bindings are per texture unit; a param goes to the texture bound on the active one
        GlShadow.tcClearAll();
        GlShadow.tcActive(33984);
        GlShadow.tcBind(3553, 33);
        GlShadow.tcActive(33985);
        GlShadow.tcBind(3553, 34);
        GlShadow.tcActive(33984);
        assert !GlShadow.onParam(3553, 10241, 9728);
        assert GlShadow.tcParam(33, 3553, 10241, 9728) : "recorded for unit 0's texture";
        assert !GlShadow.tcParam(34, 3553, 10241, 9728) : "not for the one bound on unit 1";
        // a unit with no bind seen: the target texture is unknown, so nothing recorded can be trusted afterwards
        GlShadow.tcActive(33990);
        assert !GlShadow.onParam(3553, 10241, 9729) : "unknown texture: send";
        assert !GlShadow.tcParam(33, 3553, 10241, 9728) : "it may have been 33: forget";
        GlShadow.tcActive(33984);

        // IndieGL.glTexParameteriActual only calls GL11.glTexParameteri: a skip hook on both records in the outer one
        // and drops the real send in the inner one
        for (Class<?> c : GpuPatches.class.getDeclaredClasses()) {
            me.zed_0xff.zombie_buddy.Patch p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            assert p == null || !p.methodName().equals("glTexParameteriActual") : c.getSimpleName() + " double-hooks the parameter send";
        }

        SelfTest.load("enabled=true\n");
        GlShadow.initTc2();
        assert !GlShadow.tcGuard.on : "defaults restored";
        assert !GlShadow.tcParam(33, 3553, 10241, 9728) : "off never skips";
    }
}
