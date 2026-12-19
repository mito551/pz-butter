package pzbutter;

/** Plan 11a: world-load keys. */
final class LoadTest {
    private LoadTest() {}

    static void run() throws Exception {
        idChecksSkippedOnlyOutsideDebug();
        idChecksOffStock();
        loadingKeysOffStock();
        noLoadFadeThroughShim();
        noLoadFadeOnlyInsideExit();
        flagClearedOnThrow();
        leaveFromOtherThreadKeepsFlag();
        textureBufferWaitsLikeStock();
        textureBufferStockWhenZero();
        fileTransformRewritesOnlyInflight();
        fileInflightStockWhenUnset();
        fileInflightDefaultsWritten();
        filePoolResizes();
        filePoolResizeOrder();
        fileKnobsDefaultsWritten();
        pipelineOnlyDuringLoad();
        autoRuleResolves();
        shaderLookupMatchesStock();
        shaderBinaryCacheFlow();
        shaderCacheOffIsStock();
        shaderCacheFailureFallsBack();
        shaderManagerHandleBinds();
        shaderRealLookupMisses();
        shaderDefaultsWritten();
        loadDefaultsWritten();
        vehicleZonesMatchStock();
        vehicleZonesNoDebugNoStrings();
        loaderCpuFixesOffIsStock();
        loaderCpuFixesDefaultsWritten();
        stripCommentsMatchesReference();
        stripCommentsMatchesStock();
        scriptParserFastOffIsStock();
        scriptParserFastDefaultsWritten();
        modWatchVisitsLikeStock();
        modWatchLockPerDirectory();
        modWatchStopsOnNullWatcher();
        modWatchOffIsStock();
        modWatchIOExceptionStopsWatching();
        modWatchGuardOffKeepsLocking();
        modWatchAsyncDefaultsWritten();
        texCompressOffIsStock();
        encodeOnlyWhenStockWouldCompress();
        entryDroppedOnDispose();
        levelForNeedsExactMatch();
        encodeMatchesBc3();
        packFlagsReadThroughHandle();
        texTransformRewritesOnlyTexImage();
        texImageFallsBackOnMismatch();
        texImageUsesBc3OnMatch();
        texImageGlErrorTurnsOff();
        texCompressReadyNeedsRewriteAndDriverS3tc();
        texImageChecksFirstSmallLevel();
        packMipChainEncoded();
    }

    static void idChecksSkippedOnlyOutsideDebug() {
        assert LoadFixes.skipIdCheck(false);
        assert !LoadFixes.skipIdCheck(true);
    }

    /** Off: the shim returns before touching any game class, and the walk runs. */
    static void idChecksOffStock() {
        LoadFixes.idGuard.on = false;
        assert !LoadPatches.onIdCheck();
    }

    static void loadingKeysOffStock() {
        LoadFixes.noLoadFadeGuard.on = false;
        LoadFixes.loadExitEnter();                  // off: the holder sets no flag
        assert !LoadFixes.inLoadExit();
        assert !LoadPatches.onLoadFade();
    }

    /** On: the shim skips the fade only inside GameLoadingState.exit(), on the thread that entered it. */
    static void noLoadFadeThroughShim() {
        LoadFixes.noLoadFadeGuard.on = true;
        assert !LoadPatches.onLoadFade();
        LoadFixes.loadExitEnter();
        assert LoadPatches.onLoadFade();
        LoadFixes.loadExitLeave();
        assert !LoadPatches.onLoadFade();
        LoadFixes.noLoadFadeGuard.on = false;
    }

    static void noLoadFadeOnlyInsideExit() {
        LoadFixes.noLoadFadeGuard.on = true;
        assert !LoadFixes.skipLoadFade();
        LoadFixes.loadExitEnter();
        assert LoadFixes.skipLoadFade();
        LoadFixes.loadExitLeave();
        assert !LoadFixes.skipLoadFade();
        LoadFixes.noLoadFadeGuard.on = false;
    }

    static void leaveFromOtherThreadKeepsFlag() throws Exception {
        LoadFixes.noLoadFadeGuard.on = true;
        LoadFixes.loadExitEnter();
        Thread t = new Thread(LoadFixes::loadExitLeave);
        t.start(); t.join();
        assert LoadFixes.skipLoadFade();
        boolean[] other = new boolean[1];
        Thread u = new Thread(() -> other[0] = LoadFixes.skipLoadFade());
        u.start(); u.join();
        assert !other[0];
        LoadFixes.loadExitLeave();
        LoadFixes.noLoadFadeGuard.on = false;
    }

    static void flagClearedOnThrow() {
        try {
            Class<?> c1 = Class.forName("pzbutter.LoadPatches$GameLoadingExit");
            java.lang.reflect.Method m = c1.getMethod("exit");
            me.zed_0xff.zombie_buddy.Patch.OnExit a = m.getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnExit.class);
            assert a != null && a.onThrowable() == Throwable.class && a.suppress() == Throwable.class;
        } catch (NoSuchMethodException | ClassNotFoundException e) { throw new AssertionError(e); }
    }

    static void loadDefaultsWritten() {
        assert SelfTest.dflt("skipIdChecks=false");
        assert SelfTest.dflt("noLoadFade=false");
        assert SelfTest.dflt("noLoadingScreen=false") : "re-planned off in Plan 31 (E19)";
        assert SelfTest.dflt("shaderCache=false");
        assert SelfTest.dflt("loaderCpuFixes=true");
    }

    static void textureBufferWaitsLikeStock() {
        FileKnobs.resetForTest();
        FileKnobs.textureBufferMb = 256;
        FileKnobs.guard.on = true;
        FileKnobs.inLoad = true;
        DemandPrio.resetForTest();                              // the gate stands down while a demand task is pending
        long cap = 256L << 20;
        long[] seq = {cap + 1, cap + 1, cap + 1, cap};          // above the cap three times, then at it
        int[] i = {0}, sleeps = {0}, interrupts = {0};
        FileKnobs.bytes = () -> seq[Math.min(i[0]++, seq.length - 1)];
        // the live-bytes read is cached for 20 ms: advance the clock past the window per read so the loop re-reads like stock
        FileKnobs.nanos = new java.util.function.LongSupplier() {
            long t = 0;
            public long getAsLong() { return t += 21_000_000L; }
        };
        FileKnobs.sleeper = ms -> {
            assert ms == 20;
            sleeps[0]++;
            if (sleeps[0] == 2) { interrupts[0]++; throw new InterruptedException(); }   // stock loops on an interrupt
        };
        assert FileKnobs.onWaitFileTask();
        assert sleeps[0] == 3 && interrupts[0] == 1 && FileKnobs.guard.on;
        assert FileKnobs.bufferCapBytes() == cap;
        FileKnobs.resetForTest();
    }

    static void textureBufferStockWhenZero() {
        FileKnobs.resetForTest();
        FileKnobs.guard.on = true;                 // e.g. fileThreads set, textureBufferMb not
        FileKnobs.bytes = () -> { throw new AssertionError("must not run"); };
        assert !FileKnobs.onWaitFileTask();        // stock's own loop runs
        assert FileKnobs.bufferCapBytes() == 52428800L;
        FileKnobs.resetForTest();
    }

    static void filePoolResizes() {
        FileKnobs.resetForTest();
        zombie.fileSystem.FileSystemImpl fs = new zombie.fileSystem.FileSystemImpl();
        var h = Game.field(zombie.fileSystem.FileSystemImpl.class, "executor", java.util.concurrent.ExecutorService.class);
        var pool = (java.util.concurrent.ThreadPoolExecutor) h.get(fs);
        try {
            int stock = pool.getCorePoolSize();
            assert FileKnobs.resize(fs, 8) != null && pool.getCorePoolSize() == 8 && pool.getMaximumPoolSize() == 8;
            assert FileKnobs.resize(fs, 2) != null && pool.getCorePoolSize() == 2 && pool.getMaximumPoolSize() == 2;   // shrink: core first
            assert FileKnobs.resize(fs, 0) == null && pool.getCorePoolSize() == 2;                                     // 0: untouched
            assert FileKnobs.resize(new Object(), 8) == null;
            assert stock == (Runtime.getRuntime().availableProcessors() > 4 ? 4 : 2);
        } finally { pool.shutdownNow(); }
        FileKnobs.resetForTest();
    }

    /** Outside GameLoadingState (enter..exit) every limit answers stock: in play nothing changes. */
    static void pipelineOnlyDuringLoad() {
        FileKnobs.resetForTest();
        FileKnobs.guard.on = true;
        FileKnobs.textureBufferMb = 256;
        FileKnobs.fileInflight = 64;
        FileKnobs.bytes = () -> { throw new AssertionError("stock must run outside the load"); };
        assert !FileKnobs.onWaitFileTask() && FileKnobs.inflight() == 16;   // before the load
        FileKnobs.onLoadEnter();
        assert FileKnobs.inflight() == 64;
        FileKnobs.bytes = () -> 0L;
        assert FileKnobs.onWaitFileTask();                                 // in the load: ours (no wait below the cap)
        FileKnobs.onLoadExit();
        FileKnobs.bytes = () -> { throw new AssertionError("stock must run outside the load"); };
        assert !FileKnobs.onWaitFileTask() && FileKnobs.inflight() == 16;   // after the load
        FileKnobs.resetForTest();
    }

    /** -1: Lugli's measured rules — pool cores-2 in [5, 12] (nothing under 6 cores), buffer from the heap, 64 in flight where the pool widens. */
    static void autoRuleResolves() {
        assert FileKnobs.resolveThreads(-1, 12) == 10 && FileKnobs.resolveThreads(-1, 16) == 12
            && FileKnobs.resolveThreads(-1, 6) == 5 && FileKnobs.resolveThreads(-1, 4) == 0;
        assert FileKnobs.resolveBuffer(-1, 3L << 30) == 768 && FileKnobs.resolveBuffer(-1, 8L << 30) == 2048 && FileKnobs.resolveBuffer(-1, 2L << 30) == 512;
        assert FileKnobs.resolveBuffer(0, 8L << 30) == 0 && FileKnobs.resolveBuffer(128, 8L << 30) == 128 && FileKnobs.resolveBuffer(5, 8L << 30) == 64;
        assert FileKnobs.resolveInflight(-1, 12) == 256 && FileKnobs.resolveInflight(-1, 4) == 0;
        assert FileKnobs.resolveInflight(32, 4) == 32 && FileKnobs.resolveInflight(0, 12) == 0 && FileKnobs.resolveInflight(2, 12) == 4;
        assert FileKnobs.resolveThreads(6, 4) == 6;
    }

    static void filePoolResizeOrder() {
        assert FileKnobs.resizeOrder(4, 8)[0] == 0;
        assert FileKnobs.resizeOrder(8, 4)[0] == 1;
        assert FileKnobs.resizeOrder(4, 4)[0] == 1;
    }

    static void fileKnobsDefaultsWritten() {
        java.io.File f = SelfTest.tmp("fk.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("textureBufferMb=-1") && SelfTest.dflt("fileThreads=-1") : t;
        assert FileKnobs.autoThreads(12) == 10 && FileKnobs.autoThreads(16) == 12 && FileKnobs.autoThreads(13) == 11;
        assert FileKnobs.autoThreads(8) == 6 && FileKnobs.autoThreads(6) == 5 && FileKnobs.autoThreads(4) == 0 && FileKnobs.autoThreads(2) == 0;   // stock kept under 6 cores
    }

    static void fileTransformRewritesOnlyInflight() {
        try {
            java.io.InputStream in = ClassLoader.getSystemResourceAsStream("zombie/fileSystem/FileSystemImpl.class");
            byte[] orig = in.readAllBytes(); in.close();
            byte[] tr = FastTransform.fileInflight(orig, ClassLoader.getSystemClassLoader());
            assert tr != null;
            var cf = java.lang.classfile.ClassFile.of();
            var a = cf.parse(orig); var b = cf.parse(tr);
            assert FastTransform.fileInflightSites(a.methods().stream().filter(mm -> mm.methodName().equalsString("updateAsyncTransactions")).findFirst().get()) == 2;   // exactly the two in-flight sites
            assert a.methods().size() == b.methods().size();
            for (int k = 0; k < a.methods().size(); k++) {
                var ma = a.methods().get(k); var mb = b.methods().get(k);
                String name = ma.methodName().stringValue() + ma.methodType().stringValue();
                assert name.equals(mb.methodName().stringValue() + mb.methodType().stringValue()) : name;
                java.util.List<String> ia = invokes(ma), ib = invokes(mb);
                if (name.equals("updateAsyncTransactions()V")) {
                    assert java.util.Collections.frequency(ib, "pzbutter/FileKnobs.inflight()I") == 2 : ib;
                    assert countBipush16(mb) == 0 : ib;   // no bipush 16 left there
                    java.util.List<String> ib2 = new java.util.ArrayList<>(ib);
                    ib2.removeIf(x -> x.equals("pzbutter/FileKnobs.inflight()I"));
                    java.util.List<String> ia2 = ia;
                    assert ia2.equals(ib2) : name + "\n" + ia + "\n" + ib;
                } else {
                    assert codeText(ma).equals(codeText(mb)) : name;   // every other method unchanged
                }
            }
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    static int countBipush16(java.lang.classfile.MethodModel m) {
        int[] n = {0};
        m.code().ifPresent(c -> { for (var e : c)
            if (e instanceof java.lang.classfile.Instruction i && i instanceof java.lang.classfile.instruction.ConstantInstruction ci
                    && ci.opcode() == java.lang.classfile.Opcode.BIPUSH && ci.constantValue() instanceof Integer v && v == 16) n[0]++; });
        return n[0];
    }

    static java.util.List<String> invokes(java.lang.classfile.MethodModel m) {
        java.util.List<String> r = new java.util.ArrayList<>();
        m.code().ifPresent(c -> { for (var e : c) if (e instanceof java.lang.classfile.instruction.InvokeInstruction i)
            r.add(i.owner().asInternalName() + "." + i.name().stringValue() + i.type().stringValue()); });
        return r;
    }

    static String codeText(java.lang.classfile.MethodModel m) {
        StringBuilder sb = new StringBuilder();
        m.code().ifPresent(c -> { for (var e : c) if (e instanceof java.lang.classfile.Instruction i) sb.append(i).append('\n'); });
        return sb.toString();
    }

    static void fileInflightStockWhenUnset() {
        FileKnobs.resetForTest();
        assert FileKnobs.inflight() == 16;
        FileKnobs.resetForTest();
    }

    static void fileInflightDefaultsWritten() {
        java.io.File f = SelfTest.tmp("fi.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("fileInflight=-1") : t;
    }

    static class FakeModel { public boolean isStatic; public Object effect; }

    /** shaderBinaryCache C-205: first start compiles and saves, second start loads the binary and never compiles; a refusal compiles. */
    static void shaderBinaryCacheFlow() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("pzb-programs").toFile();
        class Fake implements ShaderBinaryCache.Gl {
            java.util.List<Integer> compiled = new java.util.ArrayList<>();
            boolean accept = true, ready = true;
            int statusReads;
            public boolean done(int p) { return ready; }
            public void compile(int s) { compiled.add(s); }
            public int programi(int p, int pname) { statusReads++; return 1; }
            public byte[] binary(int p, int[] f) { f[0] = 7; return new byte[] {1, 2, 3}; }
            long loadSleepMs;
            public boolean load(int p, int f, byte[] d) {
                try { Thread.sleep(loadSleepMs); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return accept && f == 7 && d.length == 3;
            }
            public void retrievable(int p) {}
            public String driver() { return "drv"; }
            public boolean usable() { return true; }
        }
        Fake g = new Fake();
        ShaderBinaryCache.gl = g;
        ShaderBinaryCache.dir = dir;
        java.util.function.IntSupplier bins = () -> { String[] l = dir.list((d, n) -> n.endsWith(".bin")); return l == null ? 0 : l.length; };
        for (int run = 0; run < 3; run++) {
            ShaderBinaryCache.resetForTest();
            ShaderBinaryCache.loadIndex();   // each run is a new start: only what the index file holds is known
            ShaderBinaryCache.guard.on = true;
            g.compiled.clear();
            g.accept = run != 2;
            g.loadSleepMs = run == 1 ? 120 : 0;   // F-009: a hit that holds the render thread 120 ms
            ShaderBinaryCache.onShaderSource(5, "void main(){}");
            ShaderBinaryCache.onShaderSource(6, "void frag(){}");
            boolean d5 = ShaderBinaryCache.onCompile(5), d6 = ShaderBinaryCache.onCompile(6);
            if (run == 0) assert !d5 && !d6 : "cold (VPCOLD): a source no saved program holds compiles as stock, at once";
            else {
                assert d5 && d6 : "a source a saved program holds is deferred";
                assert ShaderBinaryCache.onShaderi(5, ShaderBinaryCache.COMPILE_STATUS, 0) == 1 : "a deferred shader reads as compiled";
            }
            ShaderBinaryCache.onBind(9, 0, "vPos");
            ShaderBinaryCache.onAttach(9, 5);
            ShaderBinaryCache.onAttach(9, 6);
            boolean skipped = ShaderBinaryCache.onLink(9);
            if (run == 0) {
                assert !skipped && g.compiled.isEmpty() : "a cold miss left the compiles to stock: " + g.compiled;
                ShaderBinaryCache.onLinked(9);
                g.ready = false;   // driver still compiling on its own threads: reading the link status now would block the frame
                g.statusReads = 0;
                for (int f = 0; f < 3 * ShaderBinaryCache.DEFER_FRAMES; f++) ShaderBinaryCache.drainPendingSaves();
                assert g.statusReads == 0 : "no blocking read while the driver is busy: " + g.statusReads;
                g.ready = true;
                for (int f = 0; f <= ShaderBinaryCache.DEFER_FRAMES; f++) ShaderBinaryCache.drainPendingSaves();
                for (int i = 0; i < 100 && !new java.io.File(dir, "sources.idx").isFile(); i++) Thread.sleep(20);
                assert bins.getAsInt() == 1 && new java.io.File(dir, "sources.idx").isFile() : "saved after deferred harvest, with the index: " + java.util.Arrays.toString(dir.list());
                assert ShaderBinaryCache.slow == 0 : "fast calls are not slow";
            } else if (run == 1) {
                assert skipped && g.compiled.isEmpty() && ShaderBinaryCache.hits == 1 : "a hit loads and never compiles";
                assert ShaderBinaryCache.slow == 1 && ShaderBinaryCache.oursMaxNs >= 100_000_000L : "a 120 ms hit is counted as slow: " + ShaderBinaryCache.slow;
            } else {
                assert !skipped && ShaderBinaryCache.refused == 1 && g.compiled.size() == 2 : "a refusal compiles as stock";
                assert bins.getAsInt() == 0 : "the refused file is deleted";
            }
        }
        ShaderBinaryCache.resetForTest();
        ShaderBinaryCache.guard.on = false;
        assert !ShaderBinaryCache.onCompile(1) : "off: stock";
        ShaderBinaryCache.gl = new ShaderBinaryCache.LwjglGl();
        ShaderBinaryCache.dir = null;
    }

    static void shaderLookupMatchesStock() {
        ShaderReuse.resetForTest();
        ShaderReuse.guard.on = true;
        Object shader = new Object();
        ShaderReuse.lookup = args -> (Boolean) args[1] ? (args[0].equals("x") && !(Boolean) args[2] ? shader : null) : null;
        FakeModel m = new FakeModel();
        m.isStatic = true;
        assert ShaderReuse.onCreateShader(m, "x");
        assert m.effect == shader;
        ShaderReuse.resetForTest();
        ShaderReuse.guard.on = true;
        ShaderReuse.lookup = args -> null;
        FakeModel m2 = new FakeModel();
        m2.isStatic = true;
        assert !ShaderReuse.onCreateShader(m2, "x");
        assert m2.effect == null;
        ShaderReuse.resetForTest();
    }

    static void shaderCacheOffIsStock() {
        ShaderReuse.resetForTest();
        ShaderReuse.guard.on = false;
        FakeModel m = new FakeModel();
        m.isStatic = true;
        ShaderReuse.lookup = args -> new Object();
        assert !ShaderReuse.onCreateShader(m, "x");
        assert m.effect == null;
        assert ShaderReuse.reused == 0 && ShaderReuse.sent == 0;
        ShaderReuse.resetForTest();
    }

    static void shaderCacheFailureFallsBack() {
        ShaderReuse.resetForTest();
        ShaderReuse.guard.on = true;
        FakeModel m = new FakeModel();
        ShaderReuse.lookup = args -> { throw new RuntimeException("boom"); };
        for (int i = 0; i < 5; i++) assert !ShaderReuse.onCreateShader(m, "x");
        assert !ShaderReuse.guard.on;
        ShaderReuse.resetForTest();
    }

    /** The real path: the bound handle on ShaderManager.instance (no GL: an empty list) misses, so stock would build the shader. */
    static void shaderRealLookupMisses() {
        ShaderReuse.resetForTest();
        assert ShaderReuse.lookup.apply(new Object[] {"pzbutterNoSuchShader", true, false}) == null;
        ShaderReuse.resetForTest();
    }

    static void shaderManagerHandleBinds() {
        assert Game.method(zombie.core.skinnedmodel.shader.ShaderManager.class, "getShader",
            java.lang.invoke.MethodType.methodType(zombie.core.skinnedmodel.shader.Shader.class, String.class, boolean.class, boolean.class)) != null;
    }

    static void shaderDefaultsWritten() {
        java.io.File f = SelfTest.tmp("shader.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("shaderCache=false") : t;
    }

    static final class VZone {
        String name, type;
        int x, y, w, h, id;
        VZone(String name, String type, int x, int y, int w, int h) {
            this.name = name; this.type = type; this.x = x; this.y = y; this.w = w; this.h = h;
        }
        int getX() { return x; }
        int getY() { return y; }
    }

    static void stockDedupe(java.util.List<VZone> zones, java.util.function.BiConsumer<VZone, VZone> debug) {
        int i = 0;
        while (true) {
            if (i >= zones.size()) break;
            boolean isUnique = true;
            int k = 0;
            while (k < i) {
                VZone a = zones.get(i);
                VZone b = zones.get(k);
                if (a.getX() == b.getX() && a.getY() == b.getY() && a.h == b.h && a.w == b.w) {
                    isUnique = false;
                    if (debug != null) debug.accept(a, b);
                    break;
                }
                k++;
            }
            if (isUnique) {
                i++;
            } else {
                zones.remove(i);
            }
        }
    }

    static void vehicleZonesMatchStock() {
        java.util.Random r = new java.util.Random(12345);
        String[] names = {"a", "b", "c"};
        String[] types = {"car", "trailer"};
        for (int t = 0; t < 200; t++) {
            int n = r.nextInt(301);
            java.util.ArrayList<VZone> a = new java.util.ArrayList<>();
            java.util.ArrayList<VZone> b = new java.util.ArrayList<>();
            for (int i = 0; i < n; i++) {
                int x = r.nextInt(6);
                int y = r.nextInt(6);
                int w = r.nextInt(4) + 1;
                int h = r.nextInt(4) + 1;
                VZone z1 = new VZone(names[r.nextInt(names.length)], types[r.nextInt(types.length)], x, y, w, h);
                VZone z2 = new VZone(z1.name, z1.type, z1.x, z1.y, z1.w, z1.h);
                z1.id = i; z2.id = i;   // the same zone in both lists: debug lines must name the same removed and kept zones
                a.add(z1);
                b.add(z2);
            }
            java.util.ArrayList<String> da = new java.util.ArrayList<>();
            java.util.ArrayList<String> db = new java.util.ArrayList<>();
            java.util.function.BiConsumer<VZone, VZone> ca = (x1, y1) -> da.add(x1.id + "->" + y1.id);
            java.util.function.BiConsumer<VZone, VZone> cb = (x1, y1) -> db.add(x1.id + "->" + y1.id);
            stockDedupe(a, ca);
            VehicleZones.guard.on = true;
            VehicleZones.dedupe(b,
                z -> (((long) z.x) << 32) | (z.y & 0xffffffffL),
                z -> (((long) z.h) << 32) | (z.w & 0xffffffffL),
                cb);
            assert a.size() == b.size() : "size mismatch test " + t;
            for (int i = 0; i < a.size(); i++) {
                VZone x1 = a.get(i), y1 = b.get(i);
                assert x1.id == y1.id : "elem mismatch";   // the same survivors, in the same order
            }
            assert da.equals(db) : "debug sequence mismatch";
            VehicleZones.guard.on = false;
        }
        VehicleZones.resetForTest();
    }

    static void vehicleZonesNoDebugNoStrings() {
        VehicleZones.guard.on = true;
        java.util.ArrayList<VZone> zones = new java.util.ArrayList<>();
        zones.add(new VZone("a", "car", 1, 1, 2, 2));
        zones.add(new VZone("b", "car", 1, 1, 2, 2));
        VehicleZones.dedupe(zones, z -> (((long) z.x) << 32) | (z.y & 0xffffffffL), z -> (((long) z.h) << 32) | (z.w & 0xffffffffL), null);
        assert zones.size() == 1 && zones.get(0).name.equals("a");   // the first is kept
        VehicleZones.guard.on = false;
        VehicleZones.resetForTest();
    }

    static void loaderCpuFixesOffIsStock() {
        VehicleZones.guard.on = false;
        assert !LoadPatches.onVehicleZones(new Object());
        VehicleZones.resetForTest();
    }

    static void loaderCpuFixesDefaultsWritten() {
        java.io.File f = SelfTest.tmp("vz.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("loaderCpuFixes=true") : t;
    }

    /** Test-only transcription of stock stripComments, offset by offset. */
    static final class ScriptCommentsRef {
        static String stock(String s) {
            StringBuilder sb = new StringBuilder();
            sb.setLength(0);
            sb.append(s);
            int i1 = sb.lastIndexOf("*/");
            while (i1 != -1) {
                int i2 = sb.lastIndexOf("/*", i1 - 1);
                if (i2 == -1) break;
                int i3 = sb.lastIndexOf("*/", i1 - 1);
                if (i3 > i2) {
                    int i4 = i2;
                    i2 = sb.lastIndexOf("/*", i2 - 2);
                    if (i2 == -1) break;
                    i3 = sb.lastIndexOf("*/", i4 - 2);
                    while (i3 > i2 && i2 != -1) {
                        i4 = i2;
                        i2 = sb.lastIndexOf("/*", i2 - 2);
                        if (i2 == -1) break;
                        i3 = sb.lastIndexOf("*/", i4 - 2);
                    }
                    if (i2 == -1) break;
                }
                if (i2 == -1) break;
                sb.replace(i2, i1 + 2, "");
                i1 = sb.lastIndexOf("*/", i2);
            }
            return sb.toString();
        }
    }

    static void stripCommentsMatchesReference() {
        java.util.Random r = new java.util.Random(42);
        char[] alpha = {'/', '*', 'a', '\n', ' '};
        for (int t = 0; t < 10500; t++) {
            int len = t < 10000 ? r.nextInt(61) : r.nextInt(3001);   // short ones, then long ones (many suffix chunks)
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < len; i++) sb.append(alpha[r.nextInt(alpha.length)]);
            String s = sb.toString();
            String ref = ScriptCommentsRef.stock(s);
            assert ScriptComments.strip(s).equals(ref) : "mismatch " + t + ": " + s;
            assert ref.equals(zombie.scripting.ScriptParser.stripComments(s)) : "transcription differs from stock " + t;
        }
    }

    static void stripCommentsMatchesStock() {
        ScriptComments.guard.on = true;
        // the game root (Windows layout under Proton: media/ beside the jars); PZ_GAME as in build.sh
        String game = System.getenv("PZ_GAME") != null ? System.getenv("PZ_GAME")
            : System.getenv("HOME") + "/.steam/steam/steamapps/common/ProjectZomboid";   // user.home is a temp dir in build.sh
        java.nio.file.Path root = java.nio.file.Paths.get(game, "media", "scripts");
        if (!java.nio.file.Files.isDirectory(root)) { System.out.println("[test] stripComments vs stock: no game media here, skipped"); return; }   // CI has the jars only
        java.util.concurrent.atomic.AtomicInteger count = new java.util.concurrent.atomic.AtomicInteger();
        try (java.util.stream.Stream<java.nio.file.Path> w = java.nio.file.Files.walk(root)) {
            w.filter(p -> p.toString().endsWith(".txt")).forEach(p -> {
                try {
                    String text = java.nio.file.Files.readString(p);
                    assert ScriptComments.strip(text).equals(zombie.scripting.ScriptParser.stripComments(text)) : p;
                    count.incrementAndGet();
                } catch (java.io.IOException e) { throw new RuntimeException(e); }
            });
        } catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert count.get() > 0;
        try {   // the one large commented file the boot spends its time on (TileGeometryFile.parseFile)
            String geo = java.nio.file.Files.readString(java.nio.file.Paths.get(game, "media", "tileGeometry.txt"));
            assert geo.length() >= LoadPatches.STRIP_MIN_CHARS;
            assert ScriptComments.strip(geo).equals(zombie.scripting.ScriptParser.stripComments(geo)) : "tileGeometry.txt";
            assert LoadPatches.onScriptComments(geo) != null;          // large: ours
            Thread was = FrameClock.mainThread;
            FrameClock.mainThread = Thread.currentThread();
            try { assert LoadPatches.onScriptComments("a/*b*/c") == null; }   // small, on the main thread: stock
            finally { FrameClock.mainThread = was; }
            FrameClock.mainThread = new Thread(() -> {});
            try { assert "ac".equals(LoadPatches.onScriptComments("a/*b*/c")) : "small, off the main thread: ours (stock's shared buffer races, R-231)"; }
            finally { FrameClock.mainThread = was; }
        } catch (java.io.IOException e) { throw new RuntimeException(e); }
        ScriptComments.guard.on = false;
        ScriptComments.resetForTest();
    }

    static void scriptParserFastOffIsStock() {
        ScriptComments.guard.on = false;
        assert LoadPatches.onScriptComments("a/*b*/c") == null;
        ScriptComments.resetForTest();
    }

    static void scriptParserFastDefaultsWritten() {
        java.io.File f = SelfTest.tmp("sp.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("scriptParserFast=true") : t;
    }

    static void modWatchVisitsLikeStock() throws Exception {
        ModWatch.resetForTest();
        ModWatch.guard.on = true;
        ModWatch.watcherSupplier = () -> new Object();
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("mwv");
        java.nio.file.Files.createDirectories(root.resolve("a/b"));
        java.nio.file.Files.writeString(root.resolve("file.txt"), "x");
        java.nio.file.Files.createSymbolicLink(root.resolve("link"), root.resolve("a"));   // stock's walkFileTree does not follow links
        java.util.List<java.nio.file.Path> visited = new java.util.ArrayList<>();
        ModWatch.register = visited::add;
        ModWatch.runSync(root.toString());
        assert visited.size() == 3 && !visited.contains(root.resolve("link")) : visited;
        ModWatch.resetForTest();
    }

    static void modWatchLockPerDirectory() {
        ModWatch.resetForTest();
        ModWatch.guard.on = true;
        ModWatch.watcherSupplier = () -> new Object();
        java.nio.file.Path root;
        try { root = java.nio.file.Files.createTempDirectory("mwl"); java.nio.file.Files.createDirectories(root.resolve("a/b")); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        java.util.concurrent.atomic.AtomicInteger n = new java.util.concurrent.atomic.AtomicInteger();
        ModWatch.register = p -> { assert ModWatch.lock.getHoldCount() == 1; n.incrementAndGet(); };   // held once, per directory, not for the walk
        assert !ModWatch.lock.isHeldByCurrentThread();
        ModWatch.runSync(root.toString());
        assert n.get() == 3;
        assert !ModWatch.lock.isHeldByCurrentThread();
        ModWatch.resetForTest();
    }

    static void modWatchStopsOnNullWatcher() {
        ModWatch.resetForTest();
        ModWatch.guard.on = true;
        ModWatch.watcherSupplier = () -> null;
        java.nio.file.Path root;
        try { root = java.nio.file.Files.createTempDirectory("mws"); java.nio.file.Files.createDirectories(root.resolve("a/b")); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        java.util.concurrent.atomic.AtomicInteger n = new java.util.concurrent.atomic.AtomicInteger();
        ModWatch.register = p -> n.incrementAndGet();
        ModWatch.runSync(root.toString());
        assert n.get() == 0;
        ModWatch.resetForTest();
    }

    static void modWatchIOExceptionStopsWatching() throws Exception {
        ModWatch.resetForTest();
        ModWatch.guard.on = true;
        ModWatch.watcherSupplier = () -> new Object();
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("mwe");
        java.nio.file.Path locked = java.nio.file.Files.createDirectories(root.resolve("a/locked"));
        java.nio.file.Files.createDirectories(locked.resolve("inner"));
        java.nio.file.Files.setPosixFilePermissions(locked, java.nio.file.attribute.PosixFilePermissions.fromString("---------"));
        boolean[] dropped = {false};
        ModWatch.onIOException = () -> dropped[0] = true;
        try {
            ModWatch.runSync(root.toString());
            assert dropped[0];   // stock's registerDirRecursive sets watcher = null on the walk's IOException
        } finally {
            java.nio.file.Files.setPosixFilePermissions(locked, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
        }
        ModWatch.resetForTest();
    }

    /** A guard turned off mid-walk (modCompat at Main) no longer drops trees: the holders keep locking while the worker is active. */
    static void modWatchGuardOffKeepsLocking() throws Exception {
        ModWatch.resetForTest();
        ModWatch.guard.on = true;
        ModWatch.active = true;
        ModWatch.watcherSupplier = () -> new Object();
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("mwg");
        java.nio.file.Files.createDirectories(root.resolve("a/b/c"));
        int[] n = {0};
        ModWatch.register = p -> { n[0]++; ModWatch.guard.on = false; };   // the guard turns off after the first directory
        ModWatch.runSync(root.toString());
        assert n[0] == 4 : n[0];                    // the tree still finishes
        boolean locked = ModWatch.lockEnter();      // and the game-thread holders still lock while the worker is active
        assert locked;
        ModWatch.lockExit(locked);
        ModWatch.active = false;
        assert !ModWatch.lockEnter();               // once it is done, off means off
        ModWatch.resetForTest();
    }

    static void modWatchOffIsStock() {
        ModWatch.resetForTest();
        assert !ModWatch.onAddDirectoryRecurse("/tmp/whatever");
        ModWatch.resetForTest();
    }

    static void modWatchAsyncDefaultsWritten() {
        java.io.File f = SelfTest.tmp("mw.properties");
        f.delete();
        Settings.load(f);
        String t = "";
        try { t = java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        assert SelfTest.dflt("modWatchAsync=true") : t;
        assert SelfTest.dflt("texCompress=true") : t;
    }

    static void texCompressOffIsStock() {
        TexCompress.resetForTest();
        TexCompress.s3tc = true;
        try { zombie.core.textures.TextureID.useCompressionOption = true; } catch (Throwable t) { }
        Object img = new Object();
        TexCompress.onPackImageExit(new Object(), img);
        TexCompress.onImageExit(img, false);
        TexCompress.onDispose(img);
        assert TexCompress.encoded.isEmpty();
        assert TexCompress.encodedCount.get() == 0 : TexCompress.encodedCount.get();
        TexCompress.resetForTest();
    }

    static void encodeOnlyWhenStockWouldCompress() {
        TexCompress.resetForTest();
        TexCompress.guard.on = true;
        TexCompress.s3tc = true;
        try {
            zombie.core.textures.TextureID.useCompressionOption = false;
            assert !TexCompress.wouldCompressImage();
            assert !TexCompress.wouldCompressPack(4);
            zombie.core.textures.TextureID.useCompressionOption = true;
            assert TexCompress.wouldCompressImage();
            assert TexCompress.wouldCompressPack(4);
            assert !TexCompress.wouldCompressPack(0);
            // guard off disables both
            TexCompress.guard.on = false;
            assert !TexCompress.wouldCompressImage();
            assert !TexCompress.wouldCompressPack(4);
        } finally {
            TexCompress.resetForTest();
            try { zombie.core.textures.TextureID.useCompressionOption = false; } catch (Throwable t) { }
        }
    }

    static void entryDroppedOnDispose() {
        TexCompress.resetForTest();
        Object key = new Object();
        TexCompress.encoded.put(key, new TexCompress.Entry(new TexCompress.Level[0], false));
        TexCompress.onDispose(key);
        assert !TexCompress.encoded.containsKey(key);
        assert TexCompress.droppedCount.get() == 1;
        // a second dispose is a no-op
        TexCompress.onDispose(key);
        assert TexCompress.droppedCount.get() == 1;
        TexCompress.resetForTest();
    }

    static void levelForNeedsExactMatch() {
        TexCompress.resetForTest();
        Object id = new Object();
        java.nio.ByteBuffer rgba = java.nio.ByteBuffer.allocateDirect(16);
        TexCompress.Level L = new TexCompress.Level(rgba, 2, 2, java.nio.ByteBuffer.allocateDirect(16));
        TexCompress.encoded.put(id, new TexCompress.Entry(new TexCompress.Level[] { L }, false));
        assert TexCompress.levelFor(id, 0, rgba, 2, 2) == L;
        assert TexCompress.levelFor(id, 0, rgba, 2, 3) == null;
        assert TexCompress.levelFor(id, 0, java.nio.ByteBuffer.allocateDirect(16), 2, 2) == null;
        assert TexCompress.levelFor(id, 1, rgba, 2, 2) == null;
        assert TexCompress.levelFor(new Object(), 0, rgba, 2, 2) == null;
        TexCompress.resetForTest();
    }

    static void encodeMatchesBc3() {
        TexCompress.resetForTest();
        TexCompress.guard.on = true;
        TexCompress.s3tc = true;
        zombie.core.textures.ImageData img = null;
        try {
            java.awt.image.BufferedImage bi = new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(bi, "png", bo);
            img = new zombie.core.textures.ImageData(new java.io.ByteArrayInputStream(bo.toByteArray()), false);
        } catch (Exception e) { throw new RuntimeException(e); }
        try { zombie.core.textures.TextureID.useCompressionOption = true; } catch (Throwable t) { }
        TexCompress.onImageExit(img, false);
        assert TexCompress.encodedCount.get() == 1 : TexCompress.encodedCount.get();
        // the encode leaves the ImageData as stock has it: no mips generated, base not premultiplied (stock's no-mip path uploads it raw)
        assert !(boolean) Game.field(zombie.core.textures.ImageData.class, "preMultipliedAlphaDone", boolean.class).get(img);
        assert Game.field(zombie.core.textures.ImageData.class, "mipMaps", zombie.core.textures.MipMapLevel[].class).get(img) == null;
        assert TexCompress.encoded.get(img).levels().length == 1 && !TexCompress.encoded.get(img).mips();
        assert TexCompress.packMips(64) && !TexCompress.packMips(64 | 16) && !TexCompress.packMips(4);
        TexCompress.Level L0 = TexCompress.encoded.get(img).levels()[0];
        java.nio.ByteBuffer copy = L0.rgba.duplicate();
        int n = L0.w * L0.h * 4;
        byte[] src = new byte[n];
        copy.rewind();
        copy.get(src);
        java.nio.ByteBuffer expected = Bc3.encode(java.nio.ByteBuffer.wrap(src), L0.w, L0.h);
        byte[] exp = new byte[expected.capacity()];
        expected.duplicate().rewind().get(exp);
        byte[] got = new byte[L0.bc3.capacity()];
        L0.bc3.duplicate().rewind().get(got);
        assert java.util.Arrays.equals(exp, got);
        try { zombie.core.textures.TextureID.useCompressionOption = false; } catch (Throwable t) { }
        TexCompress.resetForTest();
    }

    /** FileTask_LoadPackImage.flags is package-private: the pack path must read it (bit 4 encodes, 0 does not). */
    static void packFlagsReadThroughHandle() {
        TexCompress.resetForTest();
        TexCompress.guard.on = true;
        TexCompress.s3tc = true;
        try {
            java.lang.reflect.Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            uf.setAccessible(true);
            Object task = ((sun.misc.Unsafe) uf.get(null)).allocateInstance(zombie.asset.FileTask_LoadPackImage.class);   // the constructor needs a live FileSystem
            java.lang.invoke.VarHandle fh = Game.field(zombie.asset.FileTask_LoadPackImage.class, "flags", int.class);
            java.awt.image.BufferedImage bi = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(bi, "png", bo);
            zombie.core.textures.TextureID.useCompressionOption = true;
            fh.set(task, 0);
            TexCompress.onPackImageExit(task, new zombie.core.textures.ImageData(new java.io.ByteArrayInputStream(bo.toByteArray()), false));
            assert TexCompress.encodedCount.get() == 0 : TexCompress.encodedCount.get();
            fh.set(task, 4);
            TexCompress.onPackImageExit(task, new zombie.core.textures.ImageData(new java.io.ByteArrayInputStream(bo.toByteArray()), false));
            assert TexCompress.encodedCount.get() == 1 : TexCompress.encodedCount.get();
        } catch (Exception e) { throw new RuntimeException(e); }
        finally {
            try { zombie.core.textures.TextureID.useCompressionOption = false; } catch (Throwable t) { }
            TexCompress.resetForTest();
        }
    }


    /** Review I1/I3: nothing is encoded unless the rewrite is in, the GPU has S3TC and the driver itself compresses GL_COMPRESSED_RGBA to S3TC. */
    static void texCompressReadyNeedsRewriteAndDriverS3tc() {
        TexCompress.resetForTest();
        final int[] fmt = {0x8058};
        TexCompress.gl = new TexCompress.Gl() {
            public void texImage2D(int t, int l, int ifmt, int w, int h, int b, int f, int ty, java.nio.ByteBuffer p) { }
            public void compressedTexImage2D(int t, int l, int ifmt, int w, int h, int b, java.nio.ByteBuffer p) { }
            public int getError() { return 0; }
            public int probeCompressedFormat() { return fmt[0]; }
        };
        assert !TexCompress.decideReady(true) && TexCompress.offReason.equals("key off");
        TexCompress.guard.on = true;
        FastTransform.setForTest("texCompress", false, "rewrite off");
        assert !TexCompress.decideReady(true) && TexCompress.offReason.equals("rewrite off");
        TexCompress.s3tc = true;
        try { zombie.core.textures.TextureID.useCompressionOption = true; } catch (Throwable t) { }
        assert !TexCompress.wouldCompressImage() && !TexCompress.wouldCompressPack(4);   // the rewrite went away after the decision
        FastTransform.setForTest("texCompress", true, "");
        assert !TexCompress.decideReady(false) && TexCompress.offReason.equals("no S3TC");
        assert !TexCompress.decideReady(true) && TexCompress.offReason.contains("0x8058") : TexCompress.offReason;   // stored uncompressed (RGBA8)
        fmt[0] = 0x83F3;
        assert TexCompress.decideReady(true) && TexCompress.probedFormat == 0x83F3;
        try { zombie.core.textures.TextureID.useCompressionOption = false; } catch (Throwable t) { }
        TexCompress.resetForTest();
    }

    /** Review M1: the first compressed level below 4x4 is checked too; an error there turns the key off and redoes that level stock. */
    static void texImageChecksFirstSmallLevel() {
        TexCompress.resetForTest();
        TexCompress.guard.on = true;
        TexCompress.s3tc = true;
        Object id = new Object();
        java.nio.ByteBuffer b4 = java.nio.ByteBuffer.allocateDirect(64), b2 = java.nio.ByteBuffer.allocateDirect(16);
        TexCompress.encoded.put(id, new TexCompress.Entry(new TexCompress.Level[] {
            new TexCompress.Level(b4, 4, 4, java.nio.ByteBuffer.allocateDirect(16)), new TexCompress.Level(b2, 2, 2, java.nio.ByteBuffer.allocateDirect(16)) }, true));
        TexCompress.current = id;
        final int[] n = {0, 0, 4};   // stock, compressed, last compressed width
        TexCompress.gl = new TexCompress.Gl() {
            public void texImage2D(int t, int l, int ifmt, int w, int h, int b, int f, int ty, java.nio.ByteBuffer p) { n[0]++; }
            public void compressedTexImage2D(int t, int l, int ifmt, int w, int h, int b, java.nio.ByteBuffer p) { n[1]++; n[2] = w; }
            public int getError() { return n[2] < 4 ? 1281 : 0; }
            public int probeCompressedFormat() { return 0x83F3; }
        };
        TexCompress.texImage2D(0, 0, 34030, 4, 4, 0, 6408, 5121, b4);
        assert TexCompress.guard.on && n[0] == 0 && n[1] == 1;
        TexCompress.texImage2D(0, 1, 34030, 2, 2, 0, 6408, 5121, b2);
        assert !TexCompress.guard.on && n[0] == 1 && n[1] == 2 && TexCompress.compressedCount.get() == 1 : n[0] + " " + n[1];
        TexCompress.resetForTest();
    }

    /** Review M5: a pack with mips (flags 4|64; call() ran initMipMaps) gets every level, the level buffers stock uploads, and stays as it was. */
    static void packMipChainEncoded() {
        TexCompress.resetForTest();
        TexCompress.guard.on = true;
        TexCompress.s3tc = true;
        try {
            java.lang.reflect.Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            uf.setAccessible(true);
            Object task = ((sun.misc.Unsafe) uf.get(null)).allocateInstance(zombie.asset.FileTask_LoadPackImage.class);
            Game.field(zombie.asset.FileTask_LoadPackImage.class, "flags", int.class).set(task, 4 | 64);
            java.awt.image.BufferedImage bi = new java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) bi.setRGB(x, y, ((x * 30) << 24) | (y * 30 << 16) | 0x4080);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(bi, "png", bo);
            zombie.core.textures.ImageData img = new zombie.core.textures.ImageData(new java.io.ByteArrayInputStream(bo.toByteArray()), false);
            img.initMipMaps();   // what call() does for flags 64
            Object mips = Game.field(zombie.core.textures.ImageData.class, "mipMaps", zombie.core.textures.MipMapLevel[].class).get(img);
            byte[] base = new byte[img.getMipMapData(0).width * img.getMipMapData(0).height * 4];
            img.getMipMapData(0).getBuffer().duplicate().rewind().get(base);
            zombie.core.textures.TextureID.useCompressionOption = true;
            TexCompress.onPackImageExit(task, img);
            TexCompress.Entry e = TexCompress.encoded.get(img);
            assert e != null && e.mips() && e.levels().length == img.getMipMapCount() && img.getMipMapCount() > 1 : e;
            for (int i = 0; i < e.levels().length; i++) {
                zombie.core.textures.MipMapLevel lvl = img.getMipMapData(i);
                TexCompress.Level L = e.levels()[i];
                assert L.rgba == lvl.getBuffer() && L.w == lvl.width && L.h == lvl.height : i;
                assert TexCompress.levelFor(img, i, lvl.getBuffer(), lvl.width, lvl.height) == L : i;
            }
            assert Game.field(zombie.core.textures.ImageData.class, "mipMaps", zombie.core.textures.MipMapLevel[].class).get(img) == mips;
            byte[] after = new byte[base.length];
            img.getMipMapData(0).getBuffer().duplicate().rewind().get(after);
            assert java.util.Arrays.equals(base, after);
        } catch (Exception e) { throw new RuntimeException(e); }
        finally {
            try { zombie.core.textures.TextureID.useCompressionOption = false; } catch (Throwable t) { }
            TexCompress.resetForTest();
        }
    }
    static void texTransformRewritesOnlyTexImage() {
        try {
            java.io.InputStream in = ClassLoader.getSystemResourceAsStream("zombie/core/textures/TextureID.class");
            byte[] orig = in.readAllBytes(); in.close();
            byte[] tr = FastTransform.texCompress(orig, ClassLoader.getSystemClassLoader());
            assert tr != null;
            var cf = java.lang.classfile.ClassFile.of();
            var a = cf.parse(orig); var b = cf.parse(tr);
            assert a.methods().size() == b.methods().size();
            boolean foundGen = false;
            for (int k = 0; k < a.methods().size(); k++) {
                var ma = a.methods().get(k); var mb = b.methods().get(k);
                String name = ma.methodName().stringValue() + ma.methodType().stringValue();
                assert name.equals(mb.methodName().stringValue() + mb.methodType().stringValue()) : name;
                java.util.List<String> ia = invokes(ma), ib = invokes(mb);
                if (name.equals("generateHwId(Z)V")) {
                    foundGen = true;
                    assert java.util.Collections.frequency(ib, "pzbutter/TexCompress.texImage2D(IIIIIIIILjava/nio/ByteBuffer;)V") == 3 : ib;
                    assert !ib.contains("org/lwjgl/opengl/GL11.glTexImage2D(IIIIIIIILjava/nio/ByteBuffer;)V") : ib;
                } else {
                    assert codeText(ma).equals(codeText(mb)) : name;
                }
            }
            assert foundGen;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    static void texImageFallsBackOnMismatch() {
        TexCompress.resetForTest();
        TexCompress.guard.on = true;
        TexCompress.s3tc = true;
        TexCompress.current = null;
        class CountingGl implements TexCompress.Gl {
            int stock = 0, comp = 0;
            public void texImage2D(int t, int l, int ifmt, int w, int h, int b, int f, int ty, java.nio.ByteBuffer p) { stock++; }
            public void compressedTexImage2D(int t, int l, int ifmt, int w, int h, int b, java.nio.ByteBuffer p) { comp++; }
            public int getError() { return 0; }
            public int probeCompressedFormat() { return 0x83F3; }
        }
        CountingGl g = new CountingGl();
        TexCompress.gl = g;
        TexCompress.texImage2D(0, 0, 34030, 4, 4, 0, 6408, 5121, java.nio.ByteBuffer.allocateDirect(64));
        assert g.stock == 1 && g.comp == 0;

        TexCompress.resetForTest();
        TexCompress.guard.on = true;
        TexCompress.s3tc = true;
        Object id = new Object();
        java.nio.ByteBuffer rgba = java.nio.ByteBuffer.allocateDirect(16);
        TexCompress.Level L2 = new TexCompress.Level(rgba, 2, 2, java.nio.ByteBuffer.allocateDirect(16));
        TexCompress.encoded.put(id, new TexCompress.Entry(new TexCompress.Level[] { L2 }, false));
        TexCompress.current = id;
        CountingGl g2 = new CountingGl();
        TexCompress.gl = g2;
        TexCompress.texImage2D(0, 0, 34028, 2, 2, 0, 6408, 5121, rgba);
        assert g2.stock == 1 && g2.comp == 0;
        TexCompress.texImage2D(0, 0, 34030, 2, 2, 0, 6408, 5121, java.nio.ByteBuffer.allocateDirect(16));   // another buffer
        TexCompress.texImage2D(0, 0, 34030, 2, 4, 0, 6408, 5121, rgba);                                     // another size
        TexCompress.texImage2D(0, 1, 34030, 2, 2, 0, 6408, 5121, rgba);                                     // a level the entry lacks
        assert g2.stock == 4 && g2.comp == 0 : g2.stock + " " + g2.comp;
        assert TexCompress.fallbackMismatchCount.get() == 3 && TexCompress.fallbackFormatCount.get() == 1;
        TexCompress.resetForTest();
    }

    static void texImageUsesBc3OnMatch() {
        TexCompress.resetForTest();
        TexCompress.guard.on = true;
        TexCompress.s3tc = true;
        zombie.core.textures.ImageData img = null;
        try {
            java.awt.image.BufferedImage bi = new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(bi, "png", bo);
            img = new zombie.core.textures.ImageData(new java.io.ByteArrayInputStream(bo.toByteArray()), false);
        } catch (Exception e) { throw new RuntimeException(e); }
        try { zombie.core.textures.TextureID.useCompressionOption = true; } catch (Throwable t) { }
        TexCompress.onImageExit(img, false);
        Object tid = textureIdWith(img, null);   // no assetParams: flags = 4, the no-mip path the entry assumed
        TexCompress.onGenerateEnter(tid, true);
        assert TexCompress.current == img;
        TexCompress.Level L0 = TexCompress.encoded.get(img).levels()[0];
        java.nio.ByteBuffer rgba = L0.rgba;
        final int[] comp = {0};
        final int[] fmt = {0};
        final java.nio.ByteBuffer[] gotBuf = {null};
        TexCompress.Gl g = new TexCompress.Gl() {
            public void texImage2D(int t, int l, int ifmt, int w, int h, int b, int f, int ty, java.nio.ByteBuffer p) { }
            public void compressedTexImage2D(int t, int l, int ifmt, int w, int h, int b, java.nio.ByteBuffer p) { comp[0]++; fmt[0] = ifmt; gotBuf[0] = p; }
            public int getError() { return 0; }
            public int probeCompressedFormat() { return 0x83F3; }
        };
        TexCompress.gl = g;
        TexCompress.texImage2D(0, 0, 34030, L0.w, L0.h, 0, 6408, 5121, rgba);
        assert comp[0] == 1 : comp[0];
        assert fmt[0] == 0x83F3;
        assert gotBuf[0] == L0.bc3;
        TexCompress.onGenerateExit();
        assert TexCompress.current == null;
        // an entry whose path disagrees with stock's (assetParams ask for mips): dropped, current stays null
        zombie.core.textures.TextureID.TextureIDAssetParams ap = new zombie.core.textures.TextureID.TextureIDAssetParams();
        Game.field(zombie.core.textures.TextureID.TextureIDAssetParams.class, "flags", int.class).set(ap, 4 | 64);
        TexCompress.onGenerateEnter(textureIdWith(img, ap), true);
        assert TexCompress.current == null && !TexCompress.encoded.containsKey(img) && TexCompress.fallbackPathCount.get() == 1;
        try { zombie.core.textures.TextureID.useCompressionOption = false; } catch (Throwable t) { }
        TexCompress.resetForTest();
    }

    /** A TextureID without its constructor (it needs GL), holding data and assetParams. */
    static Object textureIdWith(zombie.core.textures.ImageData data, zombie.core.textures.TextureID.TextureIDAssetParams ap) {
        try {
            java.lang.reflect.Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            uf.setAccessible(true);
            zombie.core.textures.TextureID t = (zombie.core.textures.TextureID) ((sun.misc.Unsafe) uf.get(null)).allocateInstance(zombie.core.textures.TextureID.class);
            Game.field(zombie.core.textures.TextureID.class, "data", zombie.core.textures.ImageData.class).set(t, data);
            t.assetParams = ap;
            return t;
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    static void texImageGlErrorTurnsOff() {
        TexCompress.resetForTest();
        TexCompress.guard.on = true;
        TexCompress.s3tc = true;
        zombie.core.textures.ImageData img = null;
        try {
            java.awt.image.BufferedImage bi = new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(bi, "png", bo);
            img = new zombie.core.textures.ImageData(new java.io.ByteArrayInputStream(bo.toByteArray()), false);
        } catch (Exception e) { throw new RuntimeException(e); }
        try { zombie.core.textures.TextureID.useCompressionOption = true; } catch (Throwable t) { }
        TexCompress.onImageExit(img, false);
        TexCompress.current = img;
        TexCompress.Level L0 = TexCompress.encoded.get(img).levels()[0];
        java.nio.ByteBuffer rgba = L0.rgba;
        final int[] stock = {0};
        TexCompress.Gl g = new TexCompress.Gl() {
            public void texImage2D(int t, int l, int ifmt, int w, int h, int b, int f, int ty, java.nio.ByteBuffer p) { stock[0]++; }
            public void compressedTexImage2D(int t, int l, int ifmt, int w, int h, int b, java.nio.ByteBuffer p) { }
            public int getError() { return 1281; }
            public int probeCompressedFormat() { return 0x83F3; }
        };
        TexCompress.gl = g;
        TexCompress.texImage2D(0, 0, 34030, L0.w, L0.h, 0, 6408, 5121, rgba);
        assert !TexCompress.guard.on;
        assert stock[0] == 1;
        try { zombie.core.textures.TextureID.useCompressionOption = false; } catch (Throwable t) { }
        TexCompress.resetForTest();
    }
}
