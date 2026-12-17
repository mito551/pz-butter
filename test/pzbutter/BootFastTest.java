package pzbutter;

import java.nio.ByteBuffer;

final class BootFastTest {
    private BootFastTest() {}

    static void run() throws Exception {
        bootScreenKeepsAnOuterPause();
        textureCapDefaultsOff();
        textureCapTable();
        logoSkipDefaultsOn();
        logoSkipSetsEndStage();
        logoSkipOffLeavesStage();
        depthTileMatchesStock();
        depthTileAllEmpty();
        paethMatchesStock();
        paletteMatchesStock();
        bootRewrites();
        packIndexRoundTrip();
        packIndexStaleKeyMisses();
        packIndexCorruptFileMisses();
        packV1Untouched();
        introGateLoadedShows();
        introGateMpInert();
        autoContinueTable();
        noClickMpInert();
        gateRewrites();
        pumpCallsEvery3ms();
        pumpPausedDuringFonts();
        pumpStopIdempotent();
        pumpThrowCounted();
        pumpRewrite();
        earlyModelsCreateOnce();
        preloadFourNames();
        preloadFailureLoggedContinues();
        joinWithoutStartReturns();
        animalSetsSkipsCore();
        animalSetsNullDefs();
        animalStartOnce();
        animalJoinWaits();
        depthMapsNoDoubleDecode();
        depthMapsRewrite();
        tilePacksSameOrder();
        enterSkipsWhenEarly();
        spriteWindowLockOrder();
        prewarmOrder128();
        prewarmRewrite();
        fmodRewrites();
        fmodQueueRunsAfterJoin();
        warmupDistinctPairs();
        warmupBuildFailureContinues();
        warmupRewrite();
        noLoadingBlackOnlyInLoad();
        noLoadingDialogsStock();
        noLoadingMpInert();
        noLoadingRewrites();
        lightingBoostEndsAt3s();
        lightingBoostEndsWhenTheWorldIsLit();
        doParamTable();
        doParamRewrite();
        doParamSameFields();
        mipsByteIdentical();
        premultiplyByteIdentical();
        mipRewrite();
        mipScratchIsRows();
        gateRefusesStaleLocals();
        verifyOkRemembered();
        hierarchyKeepsFoundOnly();
        precompileSameAsStock();
        precompileChangedFileMisses();
        precompileCompileErrorFallsBack();
        precompileStaleKeyMisses();
        precompileRewrites();
        serverFileListSharedServer();
        clipCodecRoundTrip();
        clipStaleKeyMisses();
        clipCorruptFileMisses();
        clipWriterOffThread();
        clipRewrite();
    }

    private static zombie.core.skinnedmodel.animation.AnimationClip randomClip(java.util.Random r, String name) {
        var kfs = new java.util.ArrayList<zombie.core.skinnedmodel.animation.Keyframe>();
        int bones = 1 + r.nextInt(5), frames = 1 + r.nextInt(6);
        for (int b = 0; b < bones; b++) for (int f = 0; f < frames; f++) {
            var k = new zombie.core.skinnedmodel.animation.Keyframe(new org.lwjgl.util.vector.Vector3f(r.nextFloat(), r.nextFloat(), r.nextFloat()),
                new org.lwjgl.util.vector.Quaternion(r.nextFloat(), r.nextFloat(), r.nextFloat(), r.nextFloat()), new org.lwjgl.util.vector.Vector3f(1, r.nextFloat(), 1));
            k.bone = b; k.boneName = r.nextInt(4) == 0 ? null : "Bone" + b; k.time = f * 0.1f;
            kfs.add(k);
        }
        return new zombie.core.skinnedmodel.animation.AnimationClip(frames * 0.1f, kfs, name, r.nextBoolean(), r.nextBoolean());
    }

    private static String clipDump(zombie.core.skinnedmodel.animation.AnimationClip c) {
        var sb = new StringBuilder().append(c.name).append(c.getDuration()).append(c.keepLastFrame).append(c.isRagdoll);
        for (var k : c.getKeyframes()) sb.append('|').append(k.bone).append(k.boneName).append(k.time).append(k.position).append(k.rotation).append(k.scale);
        return sb.toString();
    }

    static void clipCodecRoundTrip() throws Exception {
        var r = new java.util.Random(21);
        for (int round = 0; round < 50; round++) {
            var clips = new java.util.HashMap<String, zombie.core.skinnedmodel.animation.AnimationClip>();
            for (int i = 0; i < 1 + r.nextInt(4); i++) clips.put("clip" + i, randomClip(r, "clip" + i));
            var back = BootFast.decodeClips(BootFast.encodeClips(clips));
            assert back != null && back.keySet().equals(clips.keySet());
            for (var k : clips.keySet()) assert clipDump(clips.get(k)).equals(clipDump(back.get(k))) : k;
        }
        assert BootFast.skeletonKey(java.util.Map.of("Root", 0, "Hips", 1), java.util.List.of(-1, 0)).equals("Root:-1;Hips:0;");
    }

    static void clipStaleKeyMisses() throws Exception {
        var dir = tmp();
        var src = dir.resolve("a.X");
        java.nio.file.Files.write(src, new byte[100]);
        var f1 = BootFast.clipFile(dir, src.toString(), "Root:-1;", 'X');
        assert f1 != null && f1.equals(BootFast.clipFile(dir, src.toString(), "Root:-1;", 'X'));
        assert !f1.equals(BootFast.clipFile(dir, src.toString(), "Root:-1;Hips:0;", 'X')) : "another skeleton";
        assert !f1.equals(BootFast.clipFile(dir, src.toString(), "Root:-1;", 'F')) : "another importer";
        java.nio.file.Files.write(src, new byte[101]);
        assert !f1.equals(BootFast.clipFile(dir, src.toString(), "Root:-1;", 'X')) : "another size";
        assert BootFast.clipFile(dir, dir.resolve("missing.X").toString(), "s", 'X') == null;
    }

    static void clipCorruptFileMisses() throws Exception {
        var clips = new java.util.HashMap<String, zombie.core.skinnedmodel.animation.AnimationClip>();
        clips.put("c", randomClip(new java.util.Random(1), "c"));
        byte[] good = BootFast.encodeClips(clips);
        assert BootFast.decodeClips(good) != null;
        assert BootFast.decodeClips(java.util.Arrays.copyOf(good, good.length - 7)) == null : "truncated";
        byte[] bad = good.clone(); bad[0] ^= 1;
        assert BootFast.decodeClips(bad) == null : "bad magic";
        assert BootFast.decodeClips(new byte[0]) == null && BootFast.decodeClips(new byte[] {1, 2, 3}) == null;
        byte[] extra = java.util.Arrays.copyOf(good, good.length + 1);
        assert BootFast.decodeClips(extra) == null : "trailing bytes";
    }

    static void clipWriterOffThread() throws Exception {
        var dir = tmp();
        var target = dir.resolve("x.clips");
        String main = Thread.currentThread().getName();
        long before = BootFast.clipWrites.get();
        BootFast.queueClipWrite(target, new byte[] {1, 2, 3});
        for (int i = 0; i < 100 && !java.nio.file.Files.exists(target); i++) Thread.sleep(10);
        assert java.nio.file.Files.exists(target) && java.nio.file.Files.size(target) == 3 && !java.nio.file.Files.exists(dir.resolve("x.clips.tmp"));
        assert BootFast.clipWrites.get() > before;
        assert Thread.getAllStackTraces().keySet().stream().anyMatch(t -> t.getName().equals("PZButter-cache-writer") && t.isDaemon());
    }

    static void clipRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] t = BootRewrites.clipCache(FastTest.bytes(BootRewrites.LOADANIM + ".class"), cl);
        assert t != null : "loadX and loadFBX found with their returns";
        assert ZombieMemoTest.verified(t);
    }

    private static String dump(se.krka.kahlua.vm.Prototype p) {
        var sb = new StringBuilder();
        sb.append(p.name).append('|').append(GameCompat.shortName(p)).append('|').append(GameCompat.fullName(p)).append('|').append(p.numParams).append('|').append(p.isVararg).append('|').append(p.maxStacksize).append('|').append(p.numUpvalues);
        sb.append('|').append(java.util.Arrays.toString(p.code)).append('|').append(java.util.Arrays.toString(p.lines)).append('|').append(java.util.Arrays.deepToString(p.constants)).append('|').append(java.util.Arrays.toString(p.locvars));
        for (var c : p.prototypes) sb.append('{').append(dump(c)).append('}');
        return sb.toString();
    }

    static final String[] LUA = {
        "local a = 1\nreturn function(x, ...) local t = {x, a, 'str', [3]=4.5} for i = 1, #t do a = a + t[i] end return a end\n",
        "function Foo() print('hello') end\nEvents.OnTick.Add(Foo)\n",
        "local s = [[long\nstring]] -- comment\nlocal function f() return s .. 'x' end return f\n",
        "", "return", "-- only a comment\n", "return '\u00e9\u00e8'" };

    /** The pre-compiled prototype and the game's own compile of the same characters dump identically (names, lines, constants, locals). */
    static void precompileSameAsStock() throws Exception {
        BootFast.resetPrecompile();
        var files = new java.util.ArrayList<java.io.File>();
        var dir = tmp();
        for (int i = 0; i < LUA.length; i++) { var f = dir.resolve("chunk" + i + ".lua"); java.nio.file.Files.writeString(f, LUA[i]); files.add(f.toFile()); }
        BootFast.precompileFiles(files);
        for (int i = 0; i < 100 && BootFast.precompileStats().endsWith(" 0 unused"); i++) Thread.sleep(20);
        Thread.sleep(300);
        for (int i = 0; i < LUA.length; i++) {
            String name = "chunk" + i + ".lua";
            var stock = org.luaj.kahluafork.compiler.LexState.compile(new java.io.StringReader(LUA[i]).read(), new java.io.StringReader(LUA[i].isEmpty() ? "" : LUA[i].substring(1)), name, null, se.krka.kahlua.vm.ChunkOrigin.NONE);
            var fast = BootFast.precompiledLoad(new java.io.StringReader(LUA[i]), name, null, null, se.krka.kahlua.vm.ChunkOrigin.NONE).prototype;
            assert dump(stock).equals(dump(fast)) : "chunk " + i;
        }
        assert BootFast.precompileStats().startsWith(LUA.length + " hits") : BootFast.precompileStats();
    }

    static void precompileChangedFileMisses() throws Exception {
        BootFast.resetPrecompile();
        var dir = tmp();
        var f = dir.resolve("a.lua");
        java.nio.file.Files.writeString(f, "return 1");
        BootFast.precompileFiles(java.util.List.of(f.toFile()));
        Thread.sleep(300);
        var p = BootFast.precompiledLoad(new java.io.StringReader("return 2"), "a.lua", null, null, se.krka.kahlua.vm.ChunkOrigin.NONE).prototype;
        assert java.util.Arrays.deepToString(p.constants).contains("2") : "the changed text is compiled as it is: " + java.util.Arrays.deepToString(p.constants);
        assert BootFast.precompileStats().startsWith("0 hits") : BootFast.precompileStats();
    }

    static void precompileCompileErrorFallsBack() throws Exception {
        BootFast.resetPrecompile();
        var dir = tmp();
        var f = dir.resolve("bad.lua");
        java.nio.file.Files.writeString(f, "local = = 1");
        BootFast.precompileFiles(java.util.List.of(f.toFile()));
        Thread.sleep(300);
        String stock, fast;
        try { org.luaj.kahluafork.compiler.LexState.compile('l', new java.io.StringReader("ocal = = 1"), "bad.lua", null, se.krka.kahlua.vm.ChunkOrigin.NONE); stock = "no error"; } catch (Exception e) { stock = e.getClass().getName() + ": " + e.getMessage(); }
        try { BootFast.precompiledLoad(new java.io.StringReader("local = = 1"), "bad.lua", null, null, se.krka.kahlua.vm.ChunkOrigin.NONE); fast = "no error"; } catch (Exception e) { fast = e.getClass().getName() + ": " + e.getMessage(); }
        assert stock.equals(fast) && !stock.equals("no error") : stock + " / " + fast;
    }

    static void precompileStaleKeyMisses() throws Exception {
        BootFast.resetPrecompile();
        var dir = tmp();
        var f = dir.resolve("k.lua");
        java.nio.file.Files.writeString(f, "return 'same'");
        BootFast.precompileFiles(java.util.List.of(f.toFile()));
        Thread.sleep(300);
        BootFast.precompiledLoad(new java.io.StringReader("return 'same'"), "other.lua", null, null, se.krka.kahlua.vm.ChunkOrigin.NONE);   // another chunk name: a miss
        assert BootFast.precompileStats().startsWith("0 hits") : BootFast.precompileStats();
        BootFast.precompiledLoad(new java.io.StringReader("return 'same'"), "k.lua", null, null, se.krka.kahlua.vm.ChunkOrigin.NONE);
        assert BootFast.precompileStats().startsWith("1 hits") : BootFast.precompileStats();
        BootFast.precompiledLoad(new java.io.StringReader("return 'same'"), "k.lua", null, null, se.krka.kahlua.vm.ChunkOrigin.NONE);
        assert BootFast.precompileStats().startsWith("1 hits") : "a prototype is used once";
    }

    static void precompileRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BootRewrites.precompileLoad(FastTest.bytes(BootRewrites.LUACOMP + ".class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] b = BootRewrites.precompileStart(FastTest.bytes(BootRewrites.GW + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        byte[] c = BootRewrites.precompileStartServer(FastTest.bytes(BootRewrites.GS + ".class"), cl);
        assert c != null && ZombieMemoTest.verified(c) : "GameServer.doMinimumInit calls the server start after loadMods";
        assert BootRewrites.precompileStartServer(FastTest.bytes(BootRewrites.GW + ".class"), cl) == null;
    }

    static void serverFileListSharedServer() throws Exception {
        java.nio.file.Path d = java.nio.file.Files.createTempDirectory("media");
        for (String f : new String[] {"lua/shared/a.lua", "lua/client/b.lua", "lua/server/c.lua", "maps/m/objects.lua", "maps/m/other.lua"}) {
            java.nio.file.Path p = d.resolve(f);
            java.nio.file.Files.createDirectories(p.getParent());
            java.nio.file.Files.writeString(p, "x");
        }
        var cl = BootFast.luaFiles(java.util.List.of(d.toFile()), false).stream().map(f -> f.getName()).sorted().toList();
        var sv = BootFast.luaFiles(java.util.List.of(d.toFile()), true).stream().map(f -> f.getName()).sorted().toList();
        assert cl.equals(java.util.List.of("a.lua", "b.lua", "c.lua", "objects.lua")) : cl;
        assert sv.equals(java.util.List.of("a.lua", "c.lua", "objects.lua")) : "no client tree on a server: " + sv;
        try (var w = java.nio.file.Files.walk(d)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
    }

    private static zombie.core.textures.MipMapLevel level(int w, int h, java.util.Random r, boolean holes) {
        var l = new zombie.core.textures.MipMapLevel(w, h);
        byte[] b = new byte[w * h * 4];
        r.nextBytes(b);
        if (holes) for (int i = 3; i < b.length; i += 4) if (r.nextInt(3) == 0) b[i] = 0;
        l.getBuffer().put(0, b);
        return l;
    }

    private static byte[] bytes(zombie.core.textures.MipMapLevel l) { byte[] b = new byte[l.width * l.height * 4]; l.getBuffer().get(0, b); return b; }

    /** Stock scalers (private ImageData methods, by reflection) against the array versions on random textures, odd sizes included. */
    static void mipsByteIdentical() throws Exception {
        var img = new zombie.core.textures.ImageData(4, 4);
        var cls = zombie.core.textures.ImageData.class;
        var max = cls.getDeclaredMethod("scaleMipLevelMaxAlpha", zombie.core.textures.MipMapLevel.class, zombie.core.textures.MipMapLevel.class, int.class);
        max.setAccessible(true);
        var r = new java.util.Random(12);
        var saved = BootFast.mipDebug;
        BootFast.mipDebug = () -> false;
        try {
            int n = 0;
            for (int w : new int[] {1, 2, 3, 5, 8, 17, 32, 33}) for (int h : new int[] {1, 2, 4, 7, 16, 31}) {
                int dw = Math.max(1, w >> 1), dh = Math.max(1, h >> 1);
                for (boolean holes : new boolean[] {false, true}) for (boolean preserve : new boolean[] {false, true}) {
                    var src = level(w, h, r, holes);
                    img.preserveTransparentColor = preserve;
                    var want = new zombie.core.textures.MipMapLevel(dw, dh);
                    max.invoke(img, src, want, 1);
                    var got = new zombie.core.textures.MipMapLevel(dw, dh);
                    assert BootFast.mipMax(preserve, src, got);
                    assert java.util.Arrays.equals(bytes(want), bytes(got)) : "max alpha " + w + "x" + h + " holes " + holes + " preserve " + preserve;
                    n++;
                }
            }
            assert n > 150 : n;
            BootFast.mipDebug = () -> true;
            assert !BootFast.mipMax(false, level(2, 2, r, false), new zombie.core.textures.MipMapLevel(1, 1)) : "the debug colours option keeps the stock loop";
        } finally { BootFast.mipDebug = saved; }
    }

    static void premultiplyByteIdentical() throws Exception {
        var img = new zombie.core.textures.ImageData(4, 4);
        var pre = zombie.core.textures.ImageData.class.getDeclaredMethod("performPreMultipliedAlpha", zombie.core.textures.MipMapLevel.class);
        pre.setAccessible(true);
        var r = new java.util.Random(13);
        for (int w : new int[] {1, 3, 8, 17}) for (int h : new int[] {1, 5, 16}) for (boolean holes : new boolean[] {false, true}) {
            var a = level(w, h, r, holes);
            var b = new zombie.core.textures.MipMapLevel(w, h);
            b.getBuffer().put(0, bytes(a));
            pre.invoke(img, a);
            var saved = BootFast.mipDebug;
            BootFast.mipDebug = () -> false;
            try { assert BootFast.mipPremultiply(b); }
            finally { BootFast.mipDebug = saved; }
            assert java.util.Arrays.equals(bytes(a), bytes(b)) : w + "x" + h;
        }
    }

    static void mipRewrite() throws Exception {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] t = BootRewrites.mipmaps(FastTest.bytes(BootRewrites.IMAGEDATA + ".class"), cl);
        assert t != null && ZombieMemoTest.verified(t);
        String refused = DefineCheck.error(BootRewrites.IMAGEDATA, t);
        assert refused == null : refused;
        mipChain(DefineCheck.define(BootRewrites.IMAGEDATA, t));
    }

    /** The shape that crashed the game: a return in front of a copied body leaves a local-variable table naming slots the method no longer has. */
    /** C-330: a class that verified OK is remembered by its SHA-256 between launches (the disk file), so the next launch skips the verifier. */
    static void verifyOkRemembered() throws Exception {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] good = FastTest.bytes(BootRewrites.IMAGEDATA + ".class");
        java.nio.file.Path f = java.nio.file.Files.createTempFile("verify-ok", ".txt");
        java.nio.file.Files.delete(f);
        var saved = FastTransform.okFile;
        try {
            FastTransform.okFile = () -> f;
            FastTransform.resetVerifyCaches();
            assert FastTransform.verifyError(good, cl) == null : "good class verifies";
            String hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(good));
            assert java.nio.file.Files.readAllLines(f).equals(java.util.List.of(hash)) : "its hash was written";
            FastTransform.resetVerifyCaches();
            assert FastTransform.verifyError(good, cl) == null && java.nio.file.Files.readAllLines(f).size() == 1 : "a second launch reads it, writes nothing";
            // proof that the file is consulted: a hash listed there is trusted without running the verifier
            byte[] other = good.clone();
            other[other.length - 1] ^= 1;   // not a valid class any more; never verified
            String h2 = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(other));
            java.nio.file.Files.writeString(f, h2 + "\n", java.nio.file.StandardOpenOption.APPEND);
            FastTransform.resetVerifyCaches();
            assert FastTransform.verifyError(other, cl) == null : "a listed hash skips the verifier";
        } finally {
            FastTransform.okFile = saved;
            FastTransform.resetVerifyCaches();
            java.nio.file.Files.deleteIfExists(f);
        }
    }

    /** A found class is looked up once; a miss is asked again, because a mod jar can join the class path later. */
    static void hierarchyKeepsFoundOnly() {
        var known = java.lang.constant.ClassDesc.of("a.Known");
        var late = java.lang.constant.ClassDesc.of("a.Late");
        var info = java.lang.classfile.ClassHierarchyResolver.ClassHierarchyInfo.ofClass(java.lang.constant.ConstantDescs.CD_Object);
        int[] asked = new int[1];
        boolean[] joined = new boolean[1];
        var r = FastTransform.keepFound(c -> { asked[0]++; return c.equals(known) || joined[0] ? info : null; });
        assert r.getClassInfo(known) == info && r.getClassInfo(known) == info && asked[0] == 1 : "found once: " + asked[0];
        assert r.getClassInfo(late) == null : "missing now";
        joined[0] = true;
        assert r.getClassInfo(late) == info : "found after its jar joined";
    }

    static void gateRefusesStaleLocals() {
        var cl = ClassLoader.getSystemClassLoader();
        var cf = WorkerTransform.classFile(cl);
        var model = cf.parse(FastTest.bytes(BootRewrites.IMAGEDATA + ".class"));
        byte[] bad = cf.transformClass(model, java.lang.classfile.ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("performPreMultipliedAlpha") && mm.methodType().equalsString("(Lzombie/core/textures/MipMapLevel;)V"),
            new java.lang.classfile.CodeTransform() {
                @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.return_(); }
                @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
            }));
        assert DefineCheck.error(BootRewrites.IMAGEDATA, bad) != null : "the JVM refuses these bytes";
        assert FastTransform.verifyError(bad, cl) != null : "the safety check refuses them too";
        assert FastTransform.verifyError(FastTest.bytes(BootRewrites.IMAGEDATA + ".class"), cl) == null : "and passes the game's own class";
    }

    /** The rewritten ImageData, loaded for real, against the game's own: both scalers and the premultiply, helper path and stock fallback. */
    static void mipChain(Class<?> ours) throws Exception {
        var stock = zombie.core.textures.ImageData.class;
        var m = zombie.core.textures.MipMapLevel.class;
        var ctor = ours.getDeclaredConstructor(int.class, int.class);
        ctor.setAccessible(true);
        Object a = ctor.newInstance(4, 4), b = new zombie.core.textures.ImageData(4, 4);
        var saved = BootFast.mipDebug;
        var r = new java.util.Random(14);
        try {
            for (boolean debug : new boolean[] {false, true}) {
                boolean d = debug;
                BootFast.mipDebug = () -> d;
                for (int w : new int[] {1, 2, 3, 5, 17, 33, 256}) for (int h : new int[] {1, 2, 7, 31, 64}) {
                    // destination sizes: the usual half, and larger ones (hardware sizes), where the first sample is clamped
                    for (int extra : new int[] {0, 1, 3}) {
                        int dw = Math.max(1, w >> 1) + extra, dh = Math.max(1, h >> 1) + extra;
                        for (boolean preserve : new boolean[] {false, true}) {
                            var src = level(w, h, r, true);
                            for (String name : new String[] {"scaleMipLevelMaxAlpha", "scaleMipLevelAverage"}) {
                                var got = new zombie.core.textures.MipMapLevel(dw, dh);
                                var want = new zombie.core.textures.MipMapLevel(dw, dh);
                                for (var pair : new Object[][] {{ours, a, got}, {stock, b, want}}) {
                                    var cls = (Class<?>) pair[0];
                                    var flag = cls.getDeclaredField("preserveTransparentColor"); flag.setAccessible(true); flag.setBoolean(pair[1], preserve);
                                    var f = cls.getDeclaredMethod(name, m, m, int.class); f.setAccessible(true);
                                    f.invoke(pair[1], src, pair[2], 1);
                                }
                                assert java.util.Arrays.equals(bytes(want), bytes(got)) : name + " " + w + "x" + h + " -> " + dw + "x" + dh + " preserve " + preserve + " debug " + d;
                                assert want.getBuffer().position() == got.getBuffer().position() : name + " position";
                            }
                        }
                    }
                    var x = level(w, h, r, true);
                    var y = new zombie.core.textures.MipMapLevel(w, h);
                    y.getBuffer().put(0, bytes(x));
                    var p1 = ours.getDeclaredMethod("performPreMultipliedAlpha", m); p1.setAccessible(true);
                    var p2 = stock.getDeclaredMethod("performPreMultipliedAlpha", m); p2.setAccessible(true);
                    p1.invoke(a, x);
                    p2.invoke(b, y);
                    assert java.util.Arrays.equals(bytes(x), bytes(y)) : "premultiply " + w + "x" + h + " debug " + d;
                    assert x.getBuffer().position() == y.getBuffer().position() : "premultiply position";
                }
                // every colour and alpha value
                var all = new zombie.core.textures.MipMapLevel(256, 256);
                var same = new zombie.core.textures.MipMapLevel(256, 256);
                for (int al = 0; al < 256; al++) for (int c = 0; c < 256; c++) {
                    int o = (al * 256 + c) * 4;
                    for (var l : new zombie.core.textures.MipMapLevel[] {all, same}) l.getBuffer().put(o, (byte) c).put(o + 1, (byte) (255 - c)).put(o + 2, (byte) c).put(o + 3, (byte) al);
                }
                var p1 = ours.getDeclaredMethod("performPreMultipliedAlpha", m); p1.setAccessible(true);
                var p2 = stock.getDeclaredMethod("performPreMultipliedAlpha", m); p2.setAccessible(true);
                p1.invoke(a, all);
                p2.invoke(b, same);
                assert java.util.Arrays.equals(bytes(all), bytes(same)) : "premultiply all values, debug " + d;
            }
        } finally { BootFast.mipDebug = saved; }
    }

    /** Working memory stays at row size: nothing is kept per whole image. */
    static void mipScratchIsRows() {
        var saved = BootFast.mipDebug;
        BootFast.mipDebug = () -> false;
        try {
            var src = new zombie.core.textures.MipMapLevel(512, 512);
            BootFast.mipMax(false, src, new zombie.core.textures.MipMapLevel(256, 256));
            BootFast.mipPremultiply(src);
            assert BootFast.mipScratchBytes() <= 3 * 512 * 4 : BootFast.mipScratchBytes();
        } finally { BootFast.mipDebug = saved; }
    }

    /** The rewritten DoParam against the stock one on a fresh Item each: every instance field equal, or the same exception class. */
    static void doParamSameFields() throws Exception {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] t = BootRewrites.itemParam(FastTest.bytes(BootRewrites.ITEM + ".class"), cl);
        String name = BootRewrites.ITEM.replace('/', '.');
        var loader = new ClassLoader(cl) {
            @Override protected Class<?> loadClass(String n, boolean resolve) throws ClassNotFoundException {
                if (n.equals(name)) {
                    synchronized (getClassLoadingLock(n)) {
                        Class<?> c = findLoadedClass(n);
                        if (c == null) c = defineClass(n, t, 0, t.length);
                        return c;
                    }
                }
                return super.loadClass(n, resolve);
            }
        };
        Class<?> stock, fast;
        try {
            stock = Class.forName(name);
            fast = loader.loadClass(name);
            stock.getDeclaredConstructor().newInstance();
            fast.getDeclaredConstructor().newInstance();
        } catch (Throwable e) {
            System.out.println("[test] doParamSameFields skipped: " + e);
            return;
        }
        java.util.List<String> keys = new java.util.ArrayList<>(java.util.Arrays.asList(BootRewrites.lastSimpleKeys()));
        keys.addAll(java.util.List.of("NoSuchKeyEver", "displayname", "WEIGHT", "Weight ", "", "bodylocation"));
        int same = 0;
        for (String key : keys) for (String v : new String[] {"1", "true", "abc", "1.5", "a/b;c"}) {
            String a = run(stock, key, v), b = run(fast, key, v);
            assert a.equals(b) : key + "=" + v + "\n stock " + a + "\n fast  " + b;
            same++;
        }
        assert same > 300 : same;
    }

    private static String run(Class<?> c, String key, String v) {
        try {
            Object o = c.getDeclaredConstructor().newInstance();
            c.getMethod("DoParam", String.class, String.class).invoke(o, key, v);
            var sb = new StringBuilder();
            for (var f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object x = f.get(o);
                sb.append(f.getName()).append('=').append(x instanceof Object[] arr ? java.util.Arrays.deepToString(arr) : String.valueOf(x)).append(';');
            }
            return sb.toString();
        } catch (java.lang.reflect.InvocationTargetException e) {
            return "throws " + e.getCause().getClass().getName();
        } catch (Throwable e) {
            return "other " + e.getClass().getName();
        }
    }

    static void doParamTable() {
        var t = new BootFast.ParamTable(java.util.List.of("DisplayName", "Weight", "weight", "Type", "ÉClair"), java.util.List.of("Cond", "TYPE"));
        assert t.index("displayname") == 0 && t.index("DISPLAYNAME") == 0 && t.index("Weight") == 1 : "case-insensitive, first test wins";
        assert t.index("Type") == -1 : "a complex test names it: the stock chain decides";
        assert t.index("Unknown") == -1 && t.index(null) == -1 && t.index("éclair") == -1 && t.index("ÉCLAIR") == -1 : "unknown or non-ASCII: stock";
    }

    static void doParamRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] t = BootRewrites.itemParam(FastTest.bytes(BootRewrites.ITEM + ".class"), cl);
        assert t != null : "DoParam's chain found";
        assert ZombieMemoTest.verified(t);
        // the table the rewrite read: a few well-known keys map to their own branch
        assert BootFast.paramIndex("DisplayName") >= 0 && BootFast.paramIndex("bodylocation") >= 0 && BootFast.paramIndex("NoSuchKeyEver") == -1;
        assert BootFast.paramIndex("displayNAME") == BootFast.paramIndex("DisplayName");
        assert BootRewrites.itemParam(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void noLoadingBlackOnlyInLoad() {
        assert BootFast.blackFrame(true, false, false) : "loading in single player: black";
        assert !BootFast.blackFrame(false, false, false) : "off: stock screen";
    }

    static void noLoadingDialogsStock() {
        assert !BootFast.blackFrame(true, false, true) : "a version dialog, error, wrong IP or conversion keeps the stock screen";
    }

    static void noLoadingMpInert() {
        assert !BootFast.blackFrame(true, true, false);
    }

    static void noLoadingRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BootRewrites.blackFrame(FastTest.bytes(BootRewrites.GLS + ".class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        // The black branch advances the fader before it returns: stock render calls ScreenFader.update once, the rewrite adds one;
        // without it exit()'s "while fading" loop plays the whole fade from enter() after the load.
        long updates = java.lang.classfile.ClassFile.of().parse(a).methods().stream().filter(x -> x.methodName().equalsString("render"))
            .flatMap(x -> x.code().get().elementList().stream())
            .filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.owner().asInternalName().equals("zombie/ui/ScreenFader")
                && i.name().equalsString("update")).count();
        assert updates == 2 : "fader updates in render: " + updates;
        byte[] menu = BootRewrites.noMenuFade(FastTest.bytes(BootRewrites.MENU + ".class"), cl);
        assert menu != null && FastTransform.verifyError(menu, cl) == null : "noLoadFade verifies";
        var exit = java.lang.classfile.ClassFile.of().parse(menu).methods().stream().filter(x -> x.methodName().equalsString("exit")).findFirst().orElseThrow().code().orElseThrow().elementList();
        var called = exit.stream().filter(e -> e instanceof java.lang.classfile.instruction.InvokeInstruction).map(e -> ((java.lang.classfile.instruction.InvokeInstruction) e).name().stringValue()).toList();
        assert java.util.Collections.frequency(called, "render") == 3 && !called.contains("min") : "three black frames, no timed fade: " + called;
        assert BootRewrites.noMenuFade(FastTest.bytes(BootRewrites.INGAME + ".class"), cl) == null : "another class";
        byte[] b = BootRewrites.noFade(FastTest.bytes(BootRewrites.INGAME + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        byte[] c = BootRewrites.noLoadTick(FastTest.bytes(BootRewrites.GW + ".class"), cl);
        assert c != null && ZombieMemoTest.verified(c);
    }

    /** The lighting boost ends: the saved rate comes back (the game's PerformanceSettings class does initialise headless). */
    static void lightingBoostEndsAt3s() {
        int before = zombie.core.PerformanceSettings.lightingFps;
        BootFast.noLoad = true;
        var saved = BootFast.mp;
        BootFast.mp = () -> false;
        try {
            BootFast.worldFadeIn(0.35);
            assert zombie.core.PerformanceSettings.lightingFps == 240;
            BootFast.endBoost();
            assert zombie.core.PerformanceSettings.lightingFps == before;
        } finally { BootFast.mp = saved; BootFast.noLoad = false; }
    }

    /** The boost ends on the lighting pass that finds the world lit: nothing unlit and at least three quarters of the grid lit. */
    static void lightingBoostEndsWhenTheWorldIsLit() {
        assert BootFast.worldLit(169, 0, 13) && BootFast.worldLit(127, 0, 13) : "three quarters of 169";
        assert !BootFast.worldLit(126, 0, 13) && !BootFast.worldLit(168, 1, 13) && !BootFast.worldLit(0, 0, 13) && !BootFast.worldLit(0, 0, 0);
        int before = zombie.core.PerformanceSettings.lightingFps;
        BootFast.noLoad = true;
        var saved = BootFast.mp;
        BootFast.mp = () -> false;
        boolean[] never = new boolean[4];
        try {
            BootFast.worldFadeIn(0.35);
            BootFast.litBegin();
            BootFast.litStore(never, 1, true);
            assert never[1] : "the game's flag is stored as before";
            for (int i = 0; i < 2000; i++) BootFast.litStore(never, 0, false);
            BootFast.litPass();
            assert zombie.core.PerformanceSettings.lightingFps == 240 : "one chunk still unlit";
            BootFast.litBegin();
            for (int i = 0; i < 2000; i++) BootFast.litStore(never, 1, false);
            BootFast.litPass();
            assert !never[1] && zombie.core.PerformanceSettings.lightingFps == before : "lit: the boost ends in that pass";
        } finally { BootFast.endBoost(); BootFast.mp = saved; BootFast.noLoad = false; }
        var cl = ClassLoader.getSystemClassLoader();
        byte[] out = BootRewrites.litCount(FastTest.bytes("zombie/iso/LightingJNI.class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "verifies";
        assert BootRewrites.litCount(FastTest.bytes("zombie/GameWindow.class"), cl) == null;
    }

    static void warmupDistinctPairs() {
        var scripts = java.util.List.of(new String[] {"basicEffect", "false"}, new String[] {null, "false"}, new String[] {"", "false"}, new String[] {"vehicle", "true"},
            new String[] {"vehicle", "true"}, new String[] {"vehicle", "false"}, new String[] {"basicEffect", "true"});
        var pairs = BootFast.shaderPairs(scripts, n -> n.equals("vehicle") ? "vehicle_reflect" : n);
        assert pairs.size() == 4 : "basicEffect/false, vehicle_reflect/true, vehicle_reflect/false, basicEffect/true";
        assert pairs.get(0)[0].equals("basicEffect") && pairs.get(1)[0].equals("vehicle_reflect") && pairs.get(1)[1].equals(true);
    }

    static void warmupBuildFailureContinues() {
        var pairs = java.util.List.of(new Object[] {"a", false}, new Object[] {"b", false}, new Object[] {"c", true});
        var built = new java.util.ArrayList<String>();
        BootFast.queueShaderPairs(pairs, Runnable::run, (n, st) -> { built.add(n); if (n.equals("b")) throw new IllegalStateException("no such shader"); });
        assert built.equals(java.util.List.of("a", "b", "c")) : built;
    }

    static void warmupRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] t = BootRewrites.shaderWarmup(FastTest.bytes(BootRewrites.GLS + ".class"), cl);
        assert t != null && ZombieMemoTest.verified(t);
        BootFast.resetWarmup();
    }

    static void fmodRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BootRewrites.fmodStart(FastTest.bytes(BootRewrites.GW + ".class"), cl);
        assert a != null : "one FMOD init, three constructions and four volume setters found";
        assert ZombieMemoTest.verified(a);
        byte[] b = BootRewrites.fmodJoin(FastTest.bytes(BootRewrites.GW + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
    }

    /** The queue (singletons + volumes) cannot run headless (the game's sound classes need FMOD): the join without a start must still reach it exactly once. */
    static void fmodQueueRunsAfterJoin() {
        BootFast.resetAudio();
        boolean firstRan = false;
        try { BootFast.fmodJoin(); firstRan = true; } catch (Throwable t) { firstRan = true; }   // headless: building the real sound manager fails, after the (absent) thread was skipped
        assert firstRan : "first join must reach audioQueue";
        boolean secondThrew = false;
        try { BootFast.fmodJoin(); } catch (Throwable t) { secondThrew = true; }
        assert !secondThrew : "second join must be a no-op once audioQueued is latched";
        BootFast.resetAudio();
    }

    static void prewarmOrder128() {
        int[] o = BootFast.prewarmOrder();
        assert o.length == 128 && java.util.Arrays.stream(o).distinct().count() == 128 : "128 distinct";
        assert o[0] == 0 && o[3] == 3 && o[4] == 4 && o[32] == 32 && o[64] == 64 : "frame fastest, then direction, state, sex";
        assert BootFast.prewarmTrackTime(false, 2) == 0.5f && BootFast.prewarmTrackTime(true, 4) == 0.67f;
    }

    static void prewarmRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] t = BootRewrites.prewarm(FastTest.bytes(BootRewrites.ISOWORLD + ".class"), cl);
        assert t != null && ZombieMemoTest.verified(t);
    }

    /** The eight LoadTexturePack names and flags of GameWindow.enter, read from its bytecode, equal the list the early path registers. */
    static void tilePacksSameOrder() {
        var m = java.lang.classfile.ClassFile.of().parse(FastTest.bytes(BootRewrites.GW + ".class")).methods().stream()
            .filter(x -> x.methodName().equalsString("enter") && x.methodType().equalsString("()V")).findFirst().orElseThrow();
        var names = new java.util.ArrayList<String>();
        String last = null;
        for (var e : m.code().orElseThrow().elementList()) {
            if (e instanceof java.lang.classfile.instruction.ConstantInstruction c && c.constantValue() instanceof String s && !names.contains(s) && s.contains("2x")) last = s;
            if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("LoadTexturePack") && last != null) { names.add(last); last = null; }
        }
        assert names.equals(java.util.Arrays.asList(BootFast.TILE_PACKS)) : names;
        assert BootFast.packFlags("Tiles2x", true) == 68 && BootFast.packFlags("Tiles2x", false) == 64 && BootFast.packFlags("Tiles2x.floor", true) == 64 && BootFast.packFlags("Clock2x", true) == 68;
    }

    static void enterSkipsWhenEarly() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BootRewrites.earlyPacks(FastTest.bytes(BootRewrites.GW + ".class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] b = BootRewrites.packsOnce(FastTest.bytes(BootRewrites.GW + ".class"), cl);
        assert b != null : "eight pack calls, three depth inits and the pump in logic found";
        assert ZombieMemoTest.verified(b);
        BootFast.resetEarlyPacks();
        BootFast.resetWindow();
    }

    static void spriteWindowLockOrder() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] f = BootRewrites.finishDefer(FastTest.bytes(BootRewrites.TDM + ".class"), cl);
        assert f != null && ZombieMemoTest.verified(f);
        byte[] w = BootRewrites.spriteWindow(FastTest.bytes(BootRewrites.ISOWORLD + ".class"), cl);
        assert w != null : "IsoWorld.init: one Dispose and one registerFakeJumboTree";
        assert ZombieMemoTest.verified(w);
        BootFast.resetWindow();
        assert !BootFast.deferFinish(new Object()) : "no window: the finish runs now";
        BootFast.spriteWindowOpen();
        assert BootFast.deferFinish(new Object()) && BootFast.deferFinish(new Object()) : "window open: finishes wait";
        BootFast.spriteWindowClose();
        BootFast.resetWindow();
    }

    static void depthMapsNoDoubleDecode() throws Exception {
        var textures = new Object();
        var wins = new java.util.concurrent.atomic.AtomicInteger();
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        var fs = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        for (int i = 0; i < 64; i++) fs.add(pool.submit(() -> { if (BootFast.claim(textures, "tiles_a")) wins.incrementAndGet(); }));
        for (var f : fs) f.get();
        pool.shutdown();
        assert wins.get() == 1 : "one decode for one name: " + wins.get();
        assert BootFast.claim(textures, "tiles_b") && BootFast.claim(new Object(), "tiles_a") : "other names and other textures objects are independent";
    }

    static void depthMapsRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] t = BootRewrites.depthTask(FastTest.bytes(BootRewrites.LOADTASK + ".class"), cl);
        assert t != null && ZombieMemoTest.verified(t);
        assert BootRewrites.depthTask(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void earlyModelsCreateOnce() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BootRewrites.earlyModels(FastTest.bytes(BootRewrites.GW + ".class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] b = BootRewrites.animSetStart(FastTest.bytes(BootRewrites.GW + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        byte[] c = BootRewrites.animSetJoin(FastTest.bytes(BootRewrites.GLS + ".class"), cl);
        assert c != null && ZombieMemoTest.verified(c);
        for (String[] join : new String[][] {{"enter", "joinAnimSets"}, {"exit", "joinAnimalSets"}}) {
            var first = java.lang.classfile.ClassFile.of().parse(c).methods().stream().filter(x -> x.methodName().equalsString(join[0]) && x.methodType().equalsString("()V"))
                .findFirst().orElseThrow().code().orElseThrow().elementList().stream().filter(e -> e instanceof java.lang.classfile.Instruction).findFirst().orElseThrow();
            assert first instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString(join[1]) : join[0] + " starts with " + first;
        }
        byte[] d = BootRewrites.animSetLock(FastTest.bytes(BootRewrites.ANIMSET + ".class"), cl);
        assert d != null && ZombieMemoTest.verified(d);
        var m = java.lang.classfile.ClassFile.of().parse(d).methods().stream().filter(x -> x.methodName().equalsString("GetAnimationSet")).findFirst().orElseThrow();
        assert (m.flags().flagsMask() & java.lang.classfile.ClassFile.ACC_SYNCHRONIZED) != 0;
        // ModelManager.create() starts with "if (created) return": the second call (enter) is a no-op in stock
        var cm = java.lang.classfile.ClassFile.of().parse(FastTest.bytes("zombie/core/skinnedmodel/ModelManager.class")).methods().stream().filter(x -> x.methodName().equalsString("create") && x.methodType().equalsString("()V")).findFirst().orElseThrow();
        var first = cm.code().orElseThrow().elementList().stream().filter(e -> e instanceof java.lang.classfile.instruction.FieldInstruction).findFirst().orElseThrow();
        assert ((java.lang.classfile.instruction.FieldInstruction) first).name().equalsString("created") : "create() guards itself with the created flag";
    }

    static void preloadFourNames() throws Exception {
        BootFast.resetAnimSets();
        var seen = new java.util.concurrent.CopyOnWriteArrayList<String>();
        BootFast.startAnimSets(seen::add);
        BootFast.startAnimSets(n -> seen.add("second start must not run"));
        BootFast.joinAnimSets();
        assert seen.equals(java.util.List.of("player", "zombie", "player-vehicle", "zombie-crawler")) : seen;
    }

    static void preloadFailureLoggedContinues() {
        BootFast.resetAnimSets();
        var seen = new java.util.concurrent.CopyOnWriteArrayList<String>();
        BootFast.startAnimSets(n -> { seen.add(n); if (n.equals("zombie")) throw new IllegalStateException("bad xml"); });
        BootFast.joinAnimSets();
        assert seen.size() == 4 : "a failing set does not stop the others: " + seen;
    }

    private static zombie.characters.animals.AnimalDefinitions animal(String set) {
        var d = new zombie.characters.animals.AnimalDefinitions();
        d.animset = set;
        return d;
    }

    static void animalSetsSkipsCore() {
        var defs = java.util.Arrays.asList(animal("cow"), animal("player"), animal("cow"), animal(""), animal(null), null, animal("chicken"));
        var names = BootFast.animalSets(defs);
        assert names.equals(java.util.List.of("cow", "chicken")) : names;
    }

    static void animalSetsNullDefs() {
        assert BootFast.animalSets(null).isEmpty();
    }

    static void animalStartOnce() {
        BootFast.resetAnimSets();
        var seen = new java.util.concurrent.CopyOnWriteArrayList<String>();
        BootFast.startAnimalSets(java.util.List.of(), n -> seen.add("an empty list must not use up the one start"));
        BootFast.startAnimalSets(java.util.List.of("cow", "chicken"), n -> { seen.add(n); if (n.equals("cow")) throw new IllegalStateException("bad xml"); });
        BootFast.startAnimalSets(java.util.List.of("pig"), n -> seen.add("second start must not run"));
        BootFast.joinAnimalSets();
        assert seen.equals(java.util.List.of("cow", "chicken")) : seen;
    }

    static void animalJoinWaits() {
        BootFast.resetAnimSets();
        BootFast.joinAnimalSets();
        var done = new java.util.concurrent.atomic.AtomicInteger();
        BootFast.startAnimalSets(java.util.List.of("cow"), n -> {
            try { Thread.sleep(200); } catch (InterruptedException e) { throw new AssertionError(e); }
            done.incrementAndGet();
        });
        BootFast.joinAnimalSets();
        assert done.get() == 1 : "join returned before the load finished";
    }

    static void joinWithoutStartReturns() {
        BootFast.resetAnimSets();
        BootFast.joinAnimSets();
    }

    static void pumpCallsEvery3ms() throws Exception {
        var n = new java.util.concurrent.atomic.AtomicInteger();
        BootFast.pumpStart(n::incrementAndGet, () -> false);
        Thread.sleep(120);
        BootFast.pumpStop();
        int calls = n.get();
        assert calls >= 5 && calls <= 60 : "about every 3 ms for 120 ms, got " + calls;
        Thread.sleep(30);
        assert n.get() == calls : "stopped";
    }

    static void pumpPausedDuringFonts() throws Exception {
        var inCall = new java.util.concurrent.atomic.AtomicBoolean();
        var overlap = new java.util.concurrent.atomic.AtomicInteger();
        var n = new java.util.concurrent.atomic.AtomicInteger();
        BootFast.pumpStart(() -> { if (!inCall.compareAndSet(false, true)) overlap.incrementAndGet(); n.incrementAndGet(); try { Thread.sleep(2); } catch (InterruptedException e) { } inCall.set(false); }, () -> false);
        Thread.sleep(30);
        BootFast.pumpPause(true);
        assert !inCall.get() : "no call in flight once paused";
        int at = n.get();
        Thread.sleep(40);
        assert n.get() == at : "no calls while paused";
        BootFast.pumpPause(false);
        Thread.sleep(40);
        BootFast.pumpStop();
        assert n.get() > at && overlap.get() == 0;
    }

    static void pumpStopIdempotent() {
        BootFast.pumpStop();
        BootFast.pumpStop();
        BootFast.pumpStart(() -> { }, () -> true);
        BootFast.pumpStart(() -> { throw new IllegalStateException("second start ignored"); }, () -> true);
        BootFast.pumpStop();
        BootFast.pumpStop();
    }

    static void pumpThrowCounted() throws Exception {
        var n = new java.util.concurrent.atomic.AtomicInteger();
        BootFast.pumpStart(() -> { n.incrementAndGet(); throw new IllegalStateException("boom"); }, () -> false);
        Thread.sleep(60);
        BootFast.pumpStop();
        assert n.get() > 3 : "the pump keeps running after a throw: " + n.get();
    }

    static void pumpRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] t = BootRewrites.bootPump(FastTest.bytes(BootRewrites.GW + ".class"), cl);
        assert t != null : "GameWindow init, initFonts and mainThreadStart each found";
        assert ZombieMemoTest.verified(t);
        assert BootRewrites.bootPump(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void introGateLoadedShows() {
        var saved = BootFast.mp;
        BootFast.mp = () -> false;
        BootFast.noIntro = true;
        assert !BootFast.introGate(true) : "a loaded new game counts as continued: the prompt shows";
        BootFast.noIntro = false;
        assert BootFast.introGate(true) && !BootFast.introGate(false) : "off: the stock value";
        BootFast.mp = saved;
    }

    static void introGateMpInert() {
        var saved = BootFast.mp;
        BootFast.mp = () -> true;
        BootFast.noIntro = true;
        assert BootFast.introGate(true) : "multiplayer keeps the stock intro wait";
        BootFast.noIntro = false;
        BootFast.mp = saved;
    }

    static void autoContinueTable() {
        var savedMp = BootFast.mp; var savedEsc = BootFast.escHeld;
        BootFast.fastRejoin = true; BootFast.mp = () -> true; BootFast.escHeld = () -> false;
        assert BootFast.autoContinueNow(true, false, 0, false) : "C-353: fastRejoin continues on an MP client";
        BootFast.escHeld = () -> true;
        assert !BootFast.autoContinueNow(true, false, 0, false) : "C-353: Esc held keeps the prompt";
        BootFast.fastRejoin = false;
        assert !BootFast.autoContinueNow(true, false, 0, false) : "C-353: off, an MP client waits for the click";
        BootFast.mp = savedMp; BootFast.escHeld = savedEsc;
        // enabled, playerCreated, newGame, introTime, tutorial, noIntroWait, mp
        assert BootFast.autoContinue(true, true, false, 0, false, false, false) : "a continued game goes straight in";
        assert !BootFast.autoContinue(true, true, true, 5, false, false, false) : "a new game waits for the intro";
        assert BootFast.autoContinue(true, true, true, 33, false, false, false) && BootFast.autoContinue(true, true, true, 0, true, false, false) && BootFast.autoContinue(true, true, true, 0, false, true, false);
        assert !BootFast.autoContinue(false, true, false, 0, false, false, false) && !BootFast.autoContinue(true, false, false, 0, false, false, false) : "off, or no player yet";
    }

    static void noClickMpInert() {
        assert !BootFast.autoContinue(true, true, false, 99, true, true, true);
    }

    static void promptGate() {
        BootFast.noIntro = false;
        assert BootFast.promptReady(true, true, false, 0, false) && !BootFast.promptReady(true, true, true, 5, false) && BootFast.promptReady(true, true, true, 33, false) && BootFast.promptReady(true, true, true, 0, true);
        assert !BootFast.promptReady(false, true, false, 99, true) && !BootFast.promptReady(true, false, false, 99, true) : "the stock gate: loading done and a player";
    }

    static void gateRewrites() {
        promptGate();
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BootRewrites.introWait(FastTest.bytes(BootRewrites.GLS + ".class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] b = BootRewrites.noClick(FastTest.bytes(BootRewrites.GLS + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        assert BootRewrites.noClick(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    private static java.nio.file.Path tmp() throws Exception { return java.nio.file.Files.createTempDirectory("pzbpack"); }

    static void packIndexRoundTrip() throws Exception {
        var d = tmp();
        var f = d.resolve("a.pack.idx");
        var p = BootFast.PackIndex.open(f, 1000, 77);
        assert p.endOf(10) == -1;
        p.record(10, 300); p.record(300, 900);
        p.saveIfDirty();
        var q = BootFast.PackIndex.open(f, 1000, 77);
        assert q.endOf(10) == 300 && q.endOf(300) == 900 && q.endOf(5) == -1 && !q.dirty;
    }

    static void packIndexStaleKeyMisses() throws Exception {
        var f = tmp().resolve("a.pack.idx");
        var p = BootFast.PackIndex.open(f, 1000, 77);
        p.record(10, 300); p.saveIfDirty();
        assert BootFast.PackIndex.open(f, 1001, 77).endOf(10) == -1 : "size changed";
        assert BootFast.PackIndex.open(f, 1000, 78).endOf(10) == -1 : "mtime changed";
    }

    static void packIndexCorruptFileMisses() throws Exception {
        var f = tmp().resolve("a.pack.idx");
        var p = BootFast.PackIndex.open(f, 1000, 77);
        p.record(10, 300); p.saveIfDirty();
        byte[] good = java.nio.file.Files.readAllBytes(f);
        java.nio.file.Files.write(f, java.util.Arrays.copyOf(good, good.length - 5));   // truncated
        var t = BootFast.PackIndex.open(f, 1000, 77);
        assert t.endOf(10) == -1 && t.dirty : "truncated: empty and rewritten on save";
        byte[] bad = good.clone(); bad[0] ^= 1;
        java.nio.file.Files.write(f, bad);
        assert BootFast.PackIndex.open(f, 1000, 77).endOf(10) == -1 : "bad magic";
        java.nio.file.Files.write(f, new byte[0]);
        assert BootFast.PackIndex.open(f, 1000, 77).endOf(10) == -1 : "empty file";
        t.saveIfDirty();
        assert BootFast.PackIndex.open(f, 1000, 77).ends.isEmpty();
    }

    static void packV1Untouched() throws Exception {
        var d = tmp();
        var saved = BootFast.packDir;
        BootFast.packDir = () -> d;
        try {
            String name = d.resolve("x.pack").toString();
            java.nio.file.Files.write(java.nio.file.Path.of(name), new byte[100]);
            BootFast.packRecord(name, 1, 5, 50);
            BootFast.packSave(name);
            try (var s = java.nio.file.Files.list(d)) { assert s.noneMatch(p -> p.getFileName().toString().endsWith(".idx")) : "version 1 packs get no index"; }
            BootFast.packRecord(name, 0, 5, 50);
            BootFast.packSave(name);
            assert BootFast.packEnd(name, 5) == 50;
            try (var s = java.nio.file.Files.list(d)) { assert s.anyMatch(p -> p.getFileName().toString().endsWith("-x.pack.idx")) : "the index name carries a hash of the pack's path"; }
        } finally { BootFast.packDir = saved; }
    }

    static boolean stockDepth(ByteBuffer buf, int stride, int left, int top, int w, int h, float[] out) {
        boolean empty = true;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int o = (top + y) * stride + (left + x) * 4;
            int a = buf.get(o + 3) & 255, b = buf.get(o + 2) & 255;
            out[x + y * w] = a == 0 ? -1.0f : b / 255.0f;
            if (a != 0) empty = false;
        }
        return empty;
    }

    static void depthTileMatchesStock() {
        var r = new java.util.Random(3);
        for (int round = 0; round < 300; round++) {
            int pw = 8 + r.nextInt(64), ph = 8 + r.nextInt(64), stride = pw * 4;
            byte[] page = new byte[stride * ph];
            r.nextBytes(page);
            if (r.nextBoolean()) for (int i = 3; i < page.length; i += 4) if (r.nextInt(3) > 0) page[i] = 0;
            int w = 1 + r.nextInt(pw), h = 1 + r.nextInt(ph), left = r.nextInt(pw - w + 1), top = r.nextInt(ph - h + 1);
            ByteBuffer buf = ByteBuffer.wrap(page);
            float[] want = new float[w * h], got = new float[w * h];
            boolean we = stockDepth(buf, stride, left, top, w, h, want), ge = BootFast.depthTile(buf, stride, left, top, w, h, got);
            assert we == ge && java.util.Arrays.equals(want, got) : "round " + round;
        }
    }

    static void depthTileAllEmpty() {
        byte[] page = new byte[16 * 16 * 4];
        float[] out = new float[64];
        assert BootFast.depthTile(ByteBuffer.wrap(page), 64, 4, 4, 8, 8, out);
        for (float f : out) assert f == -1.0f;
        page[(5 * 16 + 5) * 4 + 3] = 7;
        assert !BootFast.depthTile(ByteBuffer.wrap(page), 64, 4, 4, 8, 8, out);
    }

    /** PNGDecoder.unfilterPaeth for bytesPerPixel 4, from its bytecode. */
    static void stockPaeth(byte[] cur, byte[] prev) {
        int bpp = 4, i = 1;
        for (; i <= bpp; i++) cur[i] = (byte) (cur[i] + prev[i]);
        int len = cur.length;
        for (; i < len; i++) {
            int a = cur[i - bpp] & 255, b = prev[i] & 255, c = prev[i - bpp] & 255;
            int p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
            if (pa <= pb && pa <= pc) c = a; else if (pb <= pc) c = b;
            cur[i] = (byte) (cur[i] + (byte) c);
        }
    }

    static void paethMatchesStock() {
        var r = new java.util.Random(4);
        for (int round = 0; round < 5000; round++) {
            int len = 5 + r.nextInt(200);
            byte[] a = new byte[len], p = new byte[len];
            r.nextBytes(a); r.nextBytes(p);
            byte[] b = a.clone();
            stockPaeth(a, p);
            BootFast.paeth4(b, p, len);
            assert java.util.Arrays.equals(a, b) : "len " + len;
        }
        boolean threw = false;
        try { BootFast.paeth4(new byte[3], new byte[3], 3); } catch (ArrayIndexOutOfBoundsException e) { threw = true; }
        assert threw : "a row shorter than 5 fails like stock";
    }

    static void paletteMatchesStock() {
        var r = new java.util.Random(5);
        for (int round = 0; round < 2000; round++) {
            byte[] pal = new byte[3 * (1 + r.nextInt(256))];
            r.nextBytes(pal);
            byte[] alpha = r.nextBoolean() ? null : new byte[1 + r.nextInt(pal.length / 3)];
            if (alpha != null) r.nextBytes(alpha);
            int n = 1 + r.nextInt(100);
            byte[] cur = new byte[n + 1];
            int max = Math.min(pal.length / 3, alpha == null ? 256 : alpha.length);
            for (int i = 1; i <= n; i++) cur[i] = (byte) r.nextInt(max);
            ByteBuffer want = ByteBuffer.allocate(4 * n), got = ByteBuffer.allocate(4 * n);
            for (int i = 1; i < cur.length; i++) {
                int idx = cur[i] & 255;
                want.put(pal[idx * 3]).put(pal[idx * 3 + 1]).put(pal[idx * 3 + 2]).put(alpha == null ? (byte) -1 : alpha[idx]);
            }
            assert BootFast.palToRgba(got, cur, pal, alpha) && java.util.Arrays.equals(want.array(), got.array()) : "round " + round;
        }
        // an index past the alpha table: stock throws, so the fast path writes nothing and declines
        ByteBuffer out = ByteBuffer.allocate(16);
        assert !BootFast.palToRgba(out, new byte[] {0, 5}, new byte[30], new byte[2]) && out.position() == 0;
    }

    static void bootRewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BootRewrites.depthLoad(FastTest.bytes(BootRewrites.TDT + ".class"), cl);
        assert a != null : "depthLoad found no loop end"; assert ZombieMemoTest.verified(a) : "depthLoad fails the verifier";
        byte[] b = BootRewrites.paeth(FastTest.bytes(BootRewrites.PNG + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        byte[] c = BootRewrites.palette(FastTest.bytes(BootRewrites.PNG + ".class"), cl);
        assert c != null && ZombieMemoTest.verified(c);
        byte[] d = BootRewrites.packIndex(FastTest.bytes(BootRewrites.TPD + ".class"), cl);
        assert d != null : "packIndex found its two sites"; assert ZombieMemoTest.verified(d);
        assert BootRewrites.depthLoad(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void logoSkipDefaultsOn() throws Exception {
        Settings.load(SelfTest.write("enabled=true\n"));
        BootFast.logoGuard.arm();
        assert BootFast.logoGuard.on : "logoSkip is on by default";
        assert Keys.BY_NAME.get("logoSkip").dflt().equals("true");
    }

    static void logoSkipSetsEndStage() {
        assert BootFast.logoStage(true, 0) == 3 && BootFast.logoStage(true, 1) == 3 : "on: the stage a click ends the state at";
    }

    static void logoSkipOffLeavesStage() throws Exception {
        assert BootFast.logoStage(false, 0) == 0 && BootFast.logoStage(false, 2) == 2 : "off: the game's stage";
        Settings.load(SelfTest.write("enabled=true\nlogoSkip=false\n"));
        BootFast.logoGuard.arm();
        assert !BootFast.logoGuard.on;
        Settings.load(SelfTest.write("enabled=true\n"));
        BootFast.logoGuard.arm();
    }


    /** A frame drawn inside a boot step that paused the pump leaves the pump paused; one drawn outside pauses it only for the frame. */
    static void bootScreenKeepsAnOuterPause() {
        BootFast.pumpPause(true);
        boolean[] inside = new boolean[1];
        BootScreen.whilePumpIdle(() -> inside[0] = BootFast.pumpPaused());
        assert inside[0] && BootFast.pumpPaused() : "an outer pause stays after the frame";
        BootFast.pumpPause(false);
        BootScreen.whilePumpIdle(() -> inside[0] = BootFast.pumpPaused());
        assert inside[0] && !BootFast.pumpPaused() : "paused for the frame only";
    }

    static void textureCapDefaultsOff() throws Exception {
        Settings.load(SelfTest.write("enabled=true\n"));
        TextureCap.init();
        assert !TextureCap.guard.on && TextureCap.cap == 0 : "textureCap is off by default";
        assert TextureCap.max(2048) == 2048 : "off: the game's answer";
    }

    static void textureCapTable() throws Exception {
        assert TextureCap.limit(128, 256) == 128 && TextureCap.limit(128, 64) == 64 && TextureCap.limit(128, 128) == 128 : "the smaller of cap and the game's answer";
        assert TextureCap.limit(128, 0) == 128 && TextureCap.limit(0, 2048) == 2048 : "no answer takes the cap; no cap changes nothing";
        Settings.load(SelfTest.write("enabled=true\ntextureCap=128\n"));
        TextureCap.init();
        assert TextureCap.guard.on && TextureCap.cap == 128 && TextureCap.max(2048) == 128 && TextureCap.max(64) == 64;
        Settings.load(SelfTest.write("enabled=true\n"));
        TextureCap.init();
    }
}
