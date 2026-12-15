package pzbutter;

import java.nio.ByteBuffer;

/** Plan 31 phase E helpers (boot and first load). Pure functions; the rewrites that call them are in BootRewrites. */
public final class BootFast {
    private BootFast() {}

    // ---- E10 animClipCache ----

    static final int CLIP_FORMAT = 1, CLIP_MAGIC = 0x504C4143;

    /** The clips of one imported animation file: name, duration, the two flags, then every keyframe (bone, bone name, time, position, rotation, scale). */
    static byte[] encodeClips(java.util.Map<String, zombie.core.skinnedmodel.animation.AnimationClip> clips) throws java.io.IOException {
        var bo = new java.io.ByteArrayOutputStream(1 << 16);
        var o = new java.io.DataOutputStream(bo);
        o.writeInt(CLIP_MAGIC); o.writeInt(CLIP_FORMAT); o.writeInt(clips.size());
        for (var e : clips.entrySet()) {
            var c = e.getValue();
            o.writeUTF(e.getKey()); o.writeUTF(c.name); o.writeFloat(c.getDuration()); o.writeBoolean(c.keepLastFrame); o.writeBoolean(c.isRagdoll);
            var kfs = c.getKeyframes();
            o.writeInt(kfs.length);
            for (var k : kfs) {
                o.writeInt(k.bone);
                o.writeBoolean(k.boneName != null);
                if (k.boneName != null) o.writeUTF(k.boneName);
                o.writeFloat(k.time);
                o.writeFloat(k.position.x); o.writeFloat(k.position.y); o.writeFloat(k.position.z);
                o.writeFloat(k.rotation.x); o.writeFloat(k.rotation.y); o.writeFloat(k.rotation.z); o.writeFloat(k.rotation.w);
                o.writeFloat(k.scale.x); o.writeFloat(k.scale.y); o.writeFloat(k.scale.z);
            }
        }
        o.writeInt(CLIP_MAGIC);
        o.flush();
        return bo.toByteArray();
    }

    /** The clips back, in the order they were written; null for a damaged or foreign file (the caller imports as stock). */
    static java.util.HashMap<String, zombie.core.skinnedmodel.animation.AnimationClip> decodeClips(byte[] b) {
        try {
            var in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(b));
            if (in.readInt() != CLIP_MAGIC || in.readInt() != CLIP_FORMAT) return null;
            int n = in.readInt();
            if (n < 0 || n > 100_000) return null;
            var out = new java.util.HashMap<String, zombie.core.skinnedmodel.animation.AnimationClip>();
            for (int i = 0; i < n; i++) {
                String key = in.readUTF(), name = in.readUTF();
                float dur = in.readFloat();
                boolean keep = in.readBoolean(), rag = in.readBoolean();
                int kn = in.readInt();
                if (kn < 0 || kn > 10_000_000) return null;
                var list = new java.util.ArrayList<zombie.core.skinnedmodel.animation.Keyframe>(kn);
                for (int j = 0; j < kn; j++) {
                    var k = new zombie.core.skinnedmodel.animation.Keyframe();
                    k.bone = in.readInt();
                    k.boneName = in.readBoolean() ? in.readUTF() : null;
                    k.time = in.readFloat();
                    k.position = new org.lwjgl.util.vector.Vector3f(in.readFloat(), in.readFloat(), in.readFloat());
                    k.rotation = new org.lwjgl.util.vector.Quaternion(in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat());
                    k.scale = new org.lwjgl.util.vector.Vector3f(in.readFloat(), in.readFloat(), in.readFloat());
                    list.add(k);
                }
                out.put(key, new zombie.core.skinnedmodel.animation.AnimationClip(dur, list, name, keep, rag));
            }
            return in.readInt() == CLIP_MAGIC && in.available() == 0 ? out : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The skeleton the clips were made for: bone names in index order and their parents. */
    static String skeletonKey(java.util.Map<String, Integer> boneIndices, java.util.List<Integer> hierarchy) {
        if (boneIndices == null) return "noskel";
        String[] names = new String[boneIndices.size()];
        for (var e : boneIndices.entrySet()) if (e.getValue() >= 0 && e.getValue() < names.length) names[e.getValue()] = e.getKey();
        var sb = new StringBuilder();
        for (int i = 0; i < names.length; i++) sb.append(names[i]).append(':').append(hierarchy != null && i < hierarchy.size() ? hierarchy.get(i) : -2).append(';');
        return sb.toString();
    }

    /** The cache file for a source file and skeleton: canonical path, size, mtime, skeleton, format; null when something cannot be read. */
    static java.nio.file.Path clipFile(java.nio.file.Path dir, String fileName, String skeleton, char kind) {
        try {
            java.io.File f = new java.io.File(fileName).getCanonicalFile();
            if (!f.isFile()) return null;
            String k = f.getPath() + '\u0001' + f.length() + '\u0001' + f.lastModified() + '\u0001' + skeleton + '\u0001' + kind + CLIP_FORMAT;
            return dir.resolve(Long.toHexString(CacheDir.hash64(k, 0x517CC1B727220A95L)) + Long.toHexString(CacheDir.hash64(k, 0x2545F4914F6CDD1DL)) + ".clips");
        } catch (Exception e) {
            return null;
        }
    }

    /** Test seam: where the clips live. */
    static java.util.function.Supplier<java.nio.file.Path> clipDir = () -> CacheDir.of("anims");
    static final java.util.concurrent.atomic.AtomicInteger clipHits = new java.util.concurrent.atomic.AtomicInteger(), clipMisses = new java.util.concurrent.atomic.AtomicInteger(), clipBad = new java.util.concurrent.atomic.AtomicInteger(), clipWrites = new java.util.concurrent.atomic.AtomicInteger();

    private static Object sceneOf(java.util.HashMap<String, zombie.core.skinnedmodel.animation.AnimationClip> clips) throws Exception {
        var sk = Class.forName("zombie.core.skinnedmodel.model.jassimp.ImportedSkeleton");
        var sc = sk.getDeclaredConstructor(); sc.setAccessible(true);
        Object s = sc.newInstance();
        var f = sk.getDeclaredField("clips"); f.setAccessible(true);
        ((java.util.HashMap<String, Object>) f.get(s)).putAll(clips);
        var pc = zombie.core.skinnedmodel.model.jassimp.ProcessedAiScene.class;
        var c = pc.getDeclaredConstructor(); c.setAccessible(true);
        Object p = c.newInstance();
        var skf = pc.getDeclaredField("skeleton"); skf.setAccessible(true); skf.set(p, s);
        return p;
    }

    @SuppressWarnings("unchecked")
    private static java.util.HashMap<String, zombie.core.skinnedmodel.animation.AnimationClip> clipsOf(Object scene) throws Exception {
        var pc = scene.getClass().getDeclaredField("skeleton"); pc.setAccessible(true);
        Object s = pc.get(scene);
        if (s == null) return null;
        var f = s.getClass().getDeclaredField("clips"); f.setAccessible(true);
        return (java.util.HashMap<String, zombie.core.skinnedmodel.animation.AnimationClip>) f.get(s);
    }

    private static String skeletonOf(Object anim) {
        try {
            var asset = (zombie.core.skinnedmodel.model.AnimationAsset) anim;
            var mesh = asset.assetParams == null ? null : asset.assetParams.animationsMesh;
            var sd = mesh == null ? null : mesh.skinningData;
            return sd == null ? "noskel" : skeletonKey(sd.boneIndices, sd.skeletonHierarchy);
        } catch (Throwable t) { return null; }
    }

    /** FileTask_LoadAnimation.loadX / loadFBX entry: the stored clips as a scene the game applies as it applies an import, or null (import as stock). */
    public static Object clipLookup(String fileName, Object anim, char kind) {
        logStatsLater();
        try {
            var dir = clipDir.get();
            String sk = skeletonOf(anim);
            if (dir == null || sk == null) return null;
            var file = clipFile(dir, fileName, sk, kind);
            if (file == null || !java.nio.file.Files.isRegularFile(file)) { clipMisses.incrementAndGet(); return null; }
            var clips = decodeClips(java.nio.file.Files.readAllBytes(file));
            if (clips == null) { clipBad.incrementAndGet(); clipMisses.incrementAndGet(); return null; }
            clipHits.incrementAndGet();
            return sceneOf(clips);
        } catch (Throwable t) {
            return null;
        }
    }

    /** After a fresh import: the clips are encoded here (the scene's map is still private to the task) and written by one daemon thread. */
    public static void clipStore(Object scene, String fileName, Object anim, char kind) {
        try {
            if (scene == null) return;
            var dir = clipDir.get();
            String sk = skeletonOf(anim);
            if (dir == null || sk == null) return;
            var file = clipFile(dir, fileName, sk, kind);
            var clips = clipsOf(scene);
            if (file == null || clips == null || clips.isEmpty() || java.nio.file.Files.exists(file)) return;
            queueClipWrite(file, encodeClips(clips));
        } catch (Throwable t) {
            // optimisation only
        }
    }

    static void queueClipWrite(java.nio.file.Path file, byte[] data) {
        CacheDir.queueWrite(file, data, Long.MAX_VALUE, clipWrites::incrementAndGet);
    }

    static String clipStats() { return clipHits + " hits, " + clipMisses + " misses, " + clipBad + " bad, " + clipWrites + " written"; }

    // ---- E11 luaPrecompile ----

    private static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.Future<se.krka.kahlua.vm.Prototype>> PRE = new java.util.concurrent.ConcurrentHashMap<>();
    private static java.util.concurrent.ExecutorService prePool;
    private static final java.util.concurrent.atomic.AtomicInteger preHits = new java.util.concurrent.atomic.AtomicInteger(), preMisses = new java.util.concurrent.atomic.AtomicInteger(), preNotReady = new java.util.concurrent.atomic.AtomicInteger();

    /** Chunk name, length and two 64-bit hashes over the characters: a changed file or another name is another key. */
    static String preKey(String name, char[] text, int len) {
        CharSequence cs = java.nio.CharBuffer.wrap(text, 0, len);
        return name + '\u0001' + len + '\u0001' + CacheDir.hash64(cs, 0x9E3779B97F4A7C15L) + '\u0001' + CacheDir.hash64(cs, 0xC2B2AE3D27D4EB4FL);
    }

    /** Compiles the characters as the game does: the first character read, the rest streamed into LexState.compile. */
    static se.krka.kahlua.vm.Prototype preCompile(char[] text, int len, String name, String src, se.krka.kahlua.vm.ChunkOrigin origin) throws java.io.IOException {
        java.io.Reader r = new java.io.CharArrayReader(text, 0, len);
        return org.luaj.kahluafork.compiler.LexState.compile(r.read(), r, name, src, origin);
    }

    static char[] readAll(java.io.Reader r, int[] len) throws java.io.IOException {
        char[] buf = new char[8192];
        int n = 0;
        for (int c; (c = r.read(buf, n, buf.length - n)) >= 0; ) {
            n += c;
            if (n == buf.length) buf = java.util.Arrays.copyOf(buf, buf.length * 2);
        }
        len[0] = n;
        return buf;
    }

    /** Submits one compile job per file (the pool is max(1, cores - 2) daemon threads, one priority below normal). */
    static void precompileFiles(java.util.List<java.io.File> files) {
        synchronized (PRE) {
            if (prePool == null) {
                int n = Math.max(1, Runtime.getRuntime().availableProcessors() - 2);
                prePool = Threads.daemonPool(n, "PZButter-lua-precompile", Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
            }
        }
        for (java.io.File f : files) {
            var task = new java.util.concurrent.FutureTask<se.krka.kahlua.vm.Prototype>(() -> {
                char[] text = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8).toCharArray();
                String name = f.getName();
                PRE_KEYS.put(f, preKey(name, text, text.length));
                return preCompile(text, text.length, name, null, se.krka.kahlua.vm.ChunkOrigin.NONE);   // the origin of the real load is stamped on when it is used
            });
            preSubmit(f, task);
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<java.io.File, String> PRE_KEYS = new java.util.concurrent.ConcurrentHashMap<>();

    private static void preSubmit(java.io.File f, java.util.concurrent.FutureTask<se.krka.kahlua.vm.Prototype> task) {
        prePool.execute(() -> {
            task.run();
            try {
                se.krka.kahlua.vm.Prototype p = task.get();
                String k = PRE_KEYS.remove(f);
                if (k != null && p != null) PRE.put(k, java.util.concurrent.CompletableFuture.completedFuture(p));
            } catch (Throwable t) {
                PRE_KEYS.remove(f);   // a file that does not compile is left to the game: it reports the error itself
            }
        });
    }

    /** LuaCompiler.loadis(Reader, name, src, env, origin): the cached prototype for these characters, or the same compile the game does. */
    public static se.krka.kahlua.vm.LuaClosure precompiledLoad(java.io.Reader r, String name, String src, se.krka.kahlua.vm.KahluaTable env, se.krka.kahlua.vm.ChunkOrigin origin) throws java.io.IOException {
        int[] len = new int[1];
        char[] text = readAll(r, len);
        se.krka.kahlua.vm.Prototype p = null;
        try {
            var f = PRE.remove(preKey(name, text, len[0]));
            if (f != null) { p = f.get(); preHits.incrementAndGet(); } else preMisses.incrementAndGet();
        } catch (Throwable t) { p = null; }
        if (p == null) p = preCompile(text, len[0], name, src, origin);
        else stampOrigin(p, origin);
        return new se.krka.kahlua.vm.LuaClosure(p, env);
    }

    /** A worker-compiled prototype carries no origin (42.23 passes it to the compiler): give the whole tree the one the load came with. Stock LuaEventManager.reroute reads the file name of every callback. */
    static void stampOrigin(se.krka.kahlua.vm.Prototype p, se.krka.kahlua.vm.ChunkOrigin origin) {
        if (p == null || origin == null) return;
        p.origin = origin;
        if (p.prototypes != null) for (se.krka.kahlua.vm.Prototype q : p.prototypes) stampOrigin(q, origin);
    }

    /** The game's media folders, then every lua file under lua/{shared,client,server} and every maps folder's objects.lua. */
    static java.util.List<java.io.File> luaFiles(java.util.List<java.io.File> mediaDirs) { return luaFiles(mediaDirs, false); }

    /** server: a dedicated server loads shared and server Lua only. */
    static java.util.List<java.io.File> luaFiles(java.util.List<java.io.File> mediaDirs, boolean server) {
        var out = new java.util.ArrayList<java.io.File>();
        for (java.io.File media : mediaDirs) {
            if (media == null) continue;
            for (String sub : server ? new String[] {"lua/shared", "lua/server"} : new String[] {"lua/shared", "lua/client", "lua/server"}) collect(new java.io.File(media, sub), false, out);
            collect(new java.io.File(media, "maps"), true, out);
        }
        return out;
    }

    private static void collect(java.io.File dir, boolean objectsOnly, java.util.List<java.io.File> out) {
        java.io.File[] kids = dir.listFiles();
        if (kids == null) return;
        java.util.Arrays.sort(kids);
        for (java.io.File k : kids) {
            if (k.isDirectory()) collect(k, objectsOnly, out);
            else if (k.getName().endsWith(".lua") && (!objectsOnly || k.getName().equals("objects.lua"))) out.add(k);
        }
    }

    /** The GameWindow.init hook, right after loadModPackFiles: the mod list is known. */
    public static void precompileStart() { start(false); }

    /** The dedicated server's hook, right after GameServer.doMinimumInit's loadMods: the same pool with the server's file list. */
    public static void precompileStartServer() { start(true); }

    private static void start(boolean server) {
        try {
            if (server && !Settings.flag("luaPrecompile")) return;
            var dirs = new java.util.ArrayList<java.io.File>();
            dirs.add(zombie.ZomboidFileSystem.instance.getMediaRootFile());
            for (String id : zombie.ZomboidFileSystem.instance.getModIDs()) {
                var mod = zombie.gameStates.ChooseGameInfo.getAvailableModDetails(id);
                if (mod == null || mod.mediaFile == null) continue;
                if (mod.mediaFile.common != null) dirs.add(mod.mediaFile.common.absoluteFile);
                if (mod.mediaFile.version != null) dirs.add(mod.mediaFile.version.absoluteFile);
            }
            var files = luaFiles(dirs, server);
            precompileFiles(files);
            Log.say("lua precompile: " + files.size() + " files queued");
            logStatsLater();
        } catch (Throwable t) {
            Log.say("lua precompile: " + t);
        }
    }

    private static boolean statsScheduled;

    /** One line with the precompile and clip-cache counters, 90 s after the boot work started. */
    static synchronized void logStatsLater() {
        if (statsScheduled) return;
        statsScheduled = true;
        Thread t = Threads.daemon(() -> {
            try { Thread.sleep(90_000); } catch (InterruptedException e) { return; }
            Log.say("boot caches: lua precompile " + precompileStats() + "; anim clips " + clipStats());
        }, "PZButter-boot-stats");
        t.start();
    }

    static String precompileStats() { return preHits + " hits, " + preMisses + " misses, " + PRE.size() + " unused"; }

    static void resetPrecompile() { PRE.clear(); preHits.set(0); preMisses.set(0); PRE_KEYS.clear(); }

    // ---- E12 mipmapArrays ----

    /** True while the world-mipmap-colour debug option is on (stock only). A test seam. */
    static java.util.function.BooleanSupplier mipDebug = () -> {
        try { return zombie.debug.DebugOptions.instance.isoSprite.worldMipmapColors.getValue(); } catch (Throwable t) { return true; }
    };

    private static final ThreadLocal<byte[][]> MIP = ThreadLocal.withInitial(() -> new byte[3][0]);

    /** Bytes this thread keeps for the mip work. A test seam. */
    static int mipScratchBytes() { int n = 0; for (byte[] a : MIP.get()) n += a.length; return n; }

    private static byte[] scratch(byte[][] s, int slot, int n) {
        if (s[slot].length < n) s[slot] = new byte[n];
        return s[slot];
    }

    /** Reciprocals for n = 0..4 counted texels: (s * RECIP[n]) >>> 16 is s / n for every s up to 4 * 255. */
    private static final int[] RECIP = {0, 65536, 32768, 21846, 16384};

    /** R, G, B and A of one little-endian RGBA texel, each in its own 16-bit lane (R lowest). */
    private static long lanes(int v) {
        long x = v & 0xFFFFFFFFL;
        return (x & 0xFF) | ((x & 0xFF00) << 8) | ((x & 0xFF0000) << 16) | ((x >>> 24) << 48);
    }

    /**
     * ImageData.scaleMipLevelMaxAlpha, one dst texel at a time from its parent texels. As stock: the first texel of a 2x2 block is clamped into the parent
     * (a destination may be larger than half), the other three count only when inside it; texels with alpha 0 do not count, except the
     * first one when transparent colours are preserved. The plain average of later levels stays the game's: it is faster than arrays.
     */
    private static void mipScale(zombie.core.textures.MipMapLevel src, zombie.core.textures.MipMapLevel dst, boolean preserve) {
        final int sw = src.width, sh = src.height, dw = dst.width, dh = dst.height;
        final int stride = sw * 4;
        final java.nio.ByteBuffer rd = src.getBuffer().duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        final java.nio.ByteBuffer out = dst.getBuffer();
        out.rewind();
        final java.nio.IntBuffer ow = out.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        for (int y = 0; y < dh; y++) {
            final int sy = 2 * y;
            final int r0 = Math.min(sy, sh - 1) * stride;   // first and right: the clamped row
            final int r1 = (sy + 1) * stride;                // below and diagonal: only read when sy + 1 < sh
            final boolean right = sy < sh, below = sy + 1 < sh;
            final int base = y * dw;
            for (int x = 0; x < dw; x++) {
                final int sx = 2 * x;
                long sum = 0;
                int n = 0;
                if (right && sx + 1 < sw) {
                    long p = rd.getLong(r0 + sx * 4);   // first and right in one read
                    int first = (int) p, rt = (int) (p >>> 32);
                    if (preserve || (first >>> 24) != 0) { sum += lanes(first); n++; }
                    if ((rt >>> 24) != 0) { sum += lanes(rt); n++; }
                } else {
                    int first = rd.getInt(r0 + Math.min(sx, sw - 1) * 4);
                    if (preserve || (first >>> 24) != 0) { sum += lanes(first); n++; }
                }
                if (below && sx < sw) {
                    if (sx + 1 < sw) {
                        long p = rd.getLong(r1 + sx * 4);   // below and diagonal in one read
                        int bl = (int) p, dg = (int) (p >>> 32);
                        if ((bl >>> 24) != 0) { sum += lanes(bl); n++; }
                        if ((dg >>> 24) != 0) { sum += lanes(dg); n++; }
                    } else {
                        int bl = rd.getInt(r1 + sx * 4);
                        if ((bl >>> 24) != 0) { sum += lanes(bl); n++; }
                    }
                }
                int m = RECIP[n];
                int r = ((((int) sum) & 0xFFFF) * m) >>> 16;
                int g = ((((int) (sum >>> 16)) & 0xFFFF) * m) >>> 16;
                int b = ((((int) (sum >>> 32)) & 0xFFFF) * m) >>> 16;
                int a = ((((int) (sum >>> 48)) & 0xFFFF) * m) >>> 16;
                ow.put(base + x, r | g << 8 | b << 16 | a << 24);
            }
        }
    }

    /** The hook of scaleMipLevelMaxAlpha: true when done (false: the debug colours are on, stock runs). */
    public static boolean mipMax(boolean preserve, zombie.core.textures.MipMapLevel src, zombie.core.textures.MipMapLevel dst) {
        if (mipDebug.getAsBoolean()) return false;
        mipScale(src, dst, preserve);
        return true;
    }

    /** x / 255 rounded down, exact for 0..65025 (every colour * alpha). */
    private static int div255(int x) { return (x + 1 + (x >> 8)) >> 8; }

    /** The hook of performPreMultipliedAlpha(level): colour * alpha / 255, rounded down as stock's float division does, a row at a time. */
    public static boolean mipPremultiply(zombie.core.textures.MipMapLevel level) {
        if (mipDebug.getAsBoolean()) return false;
        int w = level.width, h = level.height, len = w * 4;
        java.nio.ByteBuffer buf = level.getBuffer();
        byte[] row = scratch(MIP.get(), 0, len);
        for (int y = 0; y < h; y++) {
            buf.get(y * len, row, 0, len);
            for (int i = 0; i < len; i += 4) {   // no branch on alpha: it mispredicts on mixed textures
                int al = row[i + 3] & 255;
                row[i] = (byte) div255((row[i] & 255) * al);
                row[i + 1] = (byte) div255((row[i + 1] & 255) * al);
                row[i + 2] = (byte) div255((row[i + 2] & 255) * al);
            }
            buf.put(y * len, row, 0, len);
        }
        return true;
    }

    // ---- E13 itemParamSwitch ----

    /**
     * The dispatch table of Item.DoParam: simple test constants (in chain order) and the constants of the tests that are not simple (a "||" or
     * another condition: their bodies are reached some other way). A key that is plain ASCII and matches a simple test first, and matches no
     * complex test, maps to that test's index; anything else is -1 (the stock chain runs).
     */
    static final class ParamTable {
        final java.util.HashMap<String, Integer> first = new java.util.HashMap<>();
        final java.util.HashSet<String> complex = new java.util.HashSet<>();
        ParamTable(java.util.List<String> simple, java.util.Collection<String> complexConstants) {
            for (int i = 0; i < simple.size(); i++) if (ascii(simple.get(i))) first.putIfAbsent(simple.get(i).toLowerCase(java.util.Locale.ROOT), i);
            for (String c : complexConstants) complex.add(c.toLowerCase(java.util.Locale.ROOT));
            for (String c : simple) if (!ascii(c)) complex.add(c.toLowerCase(java.util.Locale.ROOT));
        }
        int index(String key) {
            if (key == null || !ascii(key)) return -1;
            String k = key.toLowerCase(java.util.Locale.ROOT);
            if (complex.contains(k)) return -1;
            Integer i = first.get(k);
            return i == null ? -1 : i;
        }
    }

    static boolean ascii(String s) { for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 127) return false; return true; }

    private static volatile ParamTable paramTable;

    /** Item.DoParam's chain constants, read once from the class's own bytecode (the rewrite passes them as one string, \u0001 separated; \u0002 between the groups). */
    public static void paramInit(String simple, String complex) {
        paramTable = new ParamTable(simple.isEmpty() ? java.util.List.of() : java.util.List.of(simple.split("\u0001")), complex.isEmpty() ? java.util.List.of() : java.util.List.of(complex.split("\u0001")));
    }

    static String[] paramKeys() { ParamTable t = paramTable; return t == null ? new String[0] : t.first.keySet().toArray(new String[0]); }

    /** The branch to jump to for this key (an index into the simple tests), or -1. */
    public static int paramIndex(String key) {
        ParamTable t = paramTable;
        return t == null ? -1 : t.index(key);
    }

    // ---- E19 noLoadingScreen ----

    static volatile boolean noLoad;
    private static int savedLightingFps = -1;
    private static long boostUntilNs;

    /** GameLoadingState.render after its black rectangle: nothing else is drawn while the world loads (single player, no error or conversion on screen). */
    public static boolean blackFrame(boolean worldVersionError, boolean unexpectedError, boolean playerWrongIP, boolean convertingWorld) {
        return blackFrame(noLoad, multiplayer(), worldVersionError || unexpectedError || playerWrongIP || convertingWorld);
    }

    static boolean blackFrame(boolean enabled, boolean mp, boolean dialogOrError) { return enabled && !mp && !dialogOrError; }

    /** The stock click-to-start gate of render: loading done, player created, and (not a new game, or the intro is over, or a tutorial; or noIntroWait). */
    public static boolean promptReady(boolean done, boolean playerCreated, boolean newGame, float introTime, boolean tutorial) {
        return done && playerCreated && (!newGame || introTime >= 33.0f || tutorial || (noIntro && !multiplayer()));
    }

    /** IngameState.enter's UIManager.FadeIn(0.35): the fade is cancelled and the lighting thread runs at 240 fps until the world is lit, three seconds at most. */
    public static void worldFadeIn(double seconds) {
        zombie.ui.UIManager.FadeIn(seconds);
        if (!noLoad || multiplayer()) return;
        try {
            zombie.ui.UIManager.setFadeInTime(0.0);
            zombie.ui.UIManager.fadeAlpha = 0.0f;
            savedLightingFps = zombie.core.PerformanceSettings.lightingFps;
            zombie.core.PerformanceSettings.lightingFps = 240;
            boostUntilNs = System.nanoTime() + 3_000_000_000L;
        } catch (Throwable t) {
            Log.say("no loading screen: " + t);
        }
    }

    /** GameWindow.logic, once per frame: the lighting boost ends after three seconds. */
    public static void noLoadTick() {
        if (boostUntilNs != 0 && System.nanoTime() >= boostUntilNs) endBoost();
    }

    // Game thread, inside LightingJNI.update: the flags its own loop writes are counted, so nothing is scanned a second time.
    private static int litChunks, unlitChunks;

    public static void litBegin() { litChunks = unlitChunks = 0; }

    /** In place of the store to IsoChunk.lightingNeverDone[player]. */
    public static void litStore(boolean[] neverDone, int player, boolean value) {
        neverDone[player] = value;
        if (boostUntilNs != 0) {
            if (value) unlitChunks++;
            else litChunks++;
        }
    }

    /** The end of a lighting pass. */
    public static void litPass() {
        if (boostUntilNs == 0) return;
        try {
            if (worldLit(litChunks, unlitChunks, zombie.iso.IsoChunkMap.chunkGridWidth)) endBoost();
        } catch (Throwable t) {
            Log.say("no loading screen: " + t);   // the three-second end still applies
        }
    }

    static boolean worldLit(int lit, int unlit, int gridWidth) { return unlit == 0 && gridWidth > 0 && lit * 4 >= gridWidth * gridWidth * 3; }

    static void endBoost() {
        boostUntilNs = 0;
        if (savedLightingFps >= 0) { zombie.core.PerformanceSettings.lightingFps = savedLightingFps; savedLightingFps = -1; }
    }

    // ---- E15 shaderWarmup ----

    private static volatile boolean warmQueued;

    /** The distinct (shader name, static) pairs the model scripts name; the name as the model manager would modify it. Order of first sight. */
    static java.util.List<Object[]> shaderPairs(java.util.List<String[]> scripts, java.util.function.UnaryOperator<String> modify) {
        var seen = new java.util.LinkedHashMap<String, Object[]>();
        for (String[] s : scripts) {
            String n = modify.apply(s[0] == null || s[0].isEmpty() ? "basicEffect" : s[0]);
            boolean st = Boolean.parseBoolean(s[1]);
            seen.putIfAbsent(n + "|" + st, new Object[] {n, st});
        }
        return new java.util.ArrayList<>(seen.values());
    }

    /** One build job per pair, run by the render thread (a failed build is logged and the rest go on). */
    static void queueShaderPairs(java.util.List<Object[]> pairs, java.util.function.Consumer<Runnable> toRender, java.util.function.BiConsumer<String, Boolean> build) {
        for (Object[] p : pairs) {
            toRender.accept(() -> {
                try { build.accept((String) p[0], (Boolean) p[1]); } catch (Throwable t) { Log.say("shader warmup " + p[0] + ": " + t); }
            });
        }
    }

    /** GameLoadingState.enter: once per session, queue the model shaders so the first model of each kind does not compile one mid-play. */
    public static void shaderWarmup() {
        if (warmQueued) return;
        warmQueued = true;
        try {
            var mm = zombie.core.skinnedmodel.ModelManager.instance;
            var h = Game.lookup(zombie.core.skinnedmodel.ModelManager.class)
                .findVirtual(zombie.core.skinnedmodel.ModelManager.class, "modifyShaderName", java.lang.invoke.MethodType.methodType(String.class, String.class));
            var scripts = new java.util.ArrayList<String[]>();
            for (var s : zombie.scripting.ScriptManager.instance.getAllModelScripts()) scripts.add(new String[] {s.shaderName, String.valueOf(s.isStatic)});
            var pairs = shaderPairs(scripts, n -> { try { return (String) h.invoke(mm, n); } catch (Throwable t) { return n; } });
            queueShaderPairs(pairs, zombie.core.opengl.RenderThread::queueInvokeOnRenderContext,
                (n, st) -> zombie.core.skinnedmodel.shader.ShaderManager.instance.getOrCreateShader(n, st, false));
            Log.say("shader warmup: " + pairs.size() + " model shaders queued");
        } catch (Throwable t) {
            Log.say("shader warmup: " + t);
        }
    }

    static void resetWarmup() { warmQueued = false; }

    // ---- E14 fmodAsync ----

    private static Thread fmodThread;
    private static volatile Throwable fmodFailure;
    private static boolean audioQueued;
    private static long fmodStartNs;

    /** The main-thread init's FMOD init call: a thread does it (the banks take about 1.6 s). */
    public static void fmodStart() {
        synchronized (BootFast.class) {
            if (fmodThread != null) return;
            fmodStartNs = System.nanoTime();
            fmodThread = Threads.daemon(() -> {
                try { fmod.fmod.FMODManager.instance.init(); } catch (Throwable t) { fmodFailure = t; }
            }, "PZButter-fmod-init");
            fmodThread.start();
        }
    }

    /** initShared, before the scripts load: wait for FMOD, then build what needs the banks (once, on this thread, as stock builds it on the main thread). */
    public static void fmodJoin() {
        Thread t;
        synchronized (BootFast.class) { t = fmodThread; fmodThread = null; }
        if (t != null) {
            long w0 = System.nanoTime();
            try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            Log.say("fmod init: " + (System.nanoTime() - fmodStartNs) / 1_000_000 + " ms on its thread, main thread waited " + (System.nanoTime() - w0) / 1_000_000 + " ms");
            if (fmodFailure != null) Log.say("fmod init failed: " + fmodFailure);
        }
        audioQueue();
    }

    /** The sound singletons and the four volume setters the main-thread init no longer runs; the same objects and values as stock. */
    static synchronized void audioQueue() {
        if (audioQueued) return;
        audioQueued = true;
        boolean off = zombie.core.Core.soundDisabled;
        zombie.SoundManager.instance = off ? new zombie.DummySoundManager() : new zombie.SoundManager();
        zombie.AmbientStreamManager.instance = off ? new zombie.DummyAmbientStreamManager() : new zombie.AmbientStreamManager();
        zombie.audio.BaseSoundBank.instance = off ? new zombie.audio.DummySoundBank() : new fmod.fmod.FMODSoundBank();
        var c = zombie.core.Core.getInstance();
        var sm = zombie.SoundManager.instance;
        sm.setSoundVolume(c.getOptionSoundVolume() / 10.0f);
        sm.setMusicVolume(c.getOptionMusicVolume() / 10.0f);
        sm.setAmbientVolume(c.getOptionAmbientVolume() / 10.0f);
        sm.setVehicleEngineVolume(c.getOptionVehicleEngineVolume() / 10.0f);
    }

    static synchronized void resetAudio() { fmodThread = null; fmodFailure = null; audioQueued = false; }

    // ---- E16 bodyAtlasPrewarm ----

    static int prewarmPerFrame = 2, prewarmDelay = 60;
    private static int prewarmTicks, prewarmNext;
    private static boolean prewarmDone;

    /** The 128 generic body textures in a fixed order: sex (male, female), state (idle, walk toward), the 8 directions, frames 0-3. Encoded sex*64 + state*32 + dir*4 + frame. */
    static int[] prewarmOrder() {
        int[] o = new int[128];
        for (int i = 0; i < 128; i++) o[i] = i;   // the nesting above is the numeric order
        return o;
    }

    /** The track time IsoZombie.renderTextureInsteadOfModel asks for: 0.67 (walk toward) or 1.0 times frame / 4. */
    static float prewarmTrackTime(boolean walk, int frame) { return (walk ? 0.67f : 1.0f) * (frame / 4.0f); }

    /** IsoWorld.render, just before the DeadBodyAtlas render: after the delay, two textures a frame until all 128 exist. Any throw ends it for the session. */
    public static void prewarmTick() {
        if (prewarmDone) return;
        try {
            if (prewarmTicks++ < prewarmDelay) return;
            var atlas = zombie.core.skinnedmodel.DeadBodyAtlas.instance;
            if (atlas == null) return;
            for (int n = 0; n < prewarmPerFrame && prewarmNext < 128; n++) {
                int c = prewarmOrder()[prewarmNext++];
                boolean female = (c & 64) != 0, walk = (c & 32) != 0;
                int dir = (c >> 2) & 7, frame = c & 3;
                atlas.getBodyTexture(female, "zombie", walk ? "walktoward" : "idle", prewarmDir(dir), frame, prewarmTrackTime(walk, frame));
            }
            if (prewarmNext >= 128) { prewarmDone = true; Log.say("body atlas prewarm: 128 textures requested"); }
        } catch (Throwable t) {
            prewarmDone = true;
            Log.say("body atlas prewarm stopped: " + t);
        }
    }

    private static zombie.iso.IsoDirections prewarmDir(int i) { return zombie.iso.IsoDirections.fromIndex(i); }

    static void resetPrewarm() { prewarmTicks = 0; prewarmNext = 0; prewarmDone = false; }

    // ---- E4 earlyTilePacks ----

    static final String[] TILE_PACKS = {"Tiles2x", "Overlays2x", "JumboTrees2x", "JumboTreesBigs2x", "Tiles2x.floor", "B42ChunkCaching2x", "B42ChunkCaching2x.floor", "Clock2x"};
    private static final java.util.Set<String> PACKS_DONE = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile boolean depthDone, mapDone, seamDone;

    /** The flags GameWindow.enter computes for the packs: compression bit, plus 64; the ".floor" packs lose bit 4. */
    static int packFlags(String pack, boolean compression) {
        int f = (compression ? 4 : 0) | 64;
        return pack.endsWith(".floor") ? f & -5 : f;
    }

    /** A LoadTexturePack call of enter(): a pack the early path already registered is not registered again. */
    public static void loadPackOnce(String name, int flags) {
        if (PACKS_DONE.contains(name)) return;
        zombie.GameWindow.LoadTexturePack(name, flags);
        PACKS_DONE.add(name);   // only once it worked: a failed pack is tried again by enter()
    }

    /** The GameWindow.initShared hook: the packs in stock order, then the depth-map managers (which queue the 218 decodes). */
    public static void earlyTilePacks() {
        pumpPause(true);   // the depth manager adds file tasks that the pump's finishes would count down at the same time
        try {
            boolean c = zombie.core.textures.TextureID.useCompression;
            for (String p : TILE_PACKS) loadPackOnce(p, packFlags(p, c));
            // enter() builds the pack lookup right after its LoadTexturePack calls; the depth maps resolve their tiles through it
            boolean ignore = zombie.core.textures.TexturePackPage.ignoreWorldItemTextures;
            zombie.core.textures.TexturePackPage.ignoreWorldItemTextures = false;
            try { zombie.GameWindow.setTexturePackLookup(); } finally { zombie.core.textures.TexturePackPage.ignoreWorldItemTextures = ignore; }
            zombie.tileDepth.TileDepthTextureManager.getInstance().init(); depthDone = true;
            zombie.tileDepth.TileDepthMapManager.instance.init(); mapDone = true;
            zombie.tileDepth.TileSeamManager.instance.init(); seamDone = true;
        } catch (Throwable t) {
            Log.say("early tile packs: " + t);   // what did not finish is done by enter() as stock
        } finally {
            pumpPause(false);
        }
    }

    public static void depthInit(zombie.tileDepth.TileDepthTextureManager m) { if (!depthDone) m.init(); }
    public static void mapInit(zombie.tileDepth.TileDepthMapManager m) { if (!mapDone) m.init(); }
    public static void seamInit(zombie.tileDepth.TileSeamManager m) { if (!seamDone) m.init(); }

    static void resetEarlyPacks() { PACKS_DONE.clear(); depthDone = mapDone = seamDone = false; }

    // The sprite window: IsoWorld.init disposes and refills the sprite maps; a depth-map finish (which walks them) that arrives meanwhile waits for the next pump.
    private static volatile boolean windowOpen;
    private static final java.util.concurrent.atomic.AtomicInteger deferred = new java.util.concurrent.atomic.AtomicInteger();
    private static volatile Object deferredMgr;

    public static void spriteWindowOpen() { windowOpen = true; }
    public static void spriteWindowClose() { windowOpen = false; }

    /** TileDepthTextureManager.finishedLoadTask entry: true = deferred (the window is open). */
    public static boolean deferFinish(Object mgr) {
        if (!windowOpen) return false;
        deferredMgr = mgr;
        deferred.incrementAndGet();
        return true;
    }

    /** GameWindow.logic, after updateAsyncTransactions (main thread): the deferred finishes run once the window is closed. */
    public static void runDeferredFinishes() {
        if (windowOpen || deferred.get() == 0) return;
        Object m = deferredMgr;
        for (int n = deferred.getAndSet(0); n > 0 && m instanceof zombie.tileDepth.TileDepthTextureManager mgr; n--) mgr.finishedLoadTask();
    }

    static void resetWindow() { windowOpen = false; deferred.set(0); deferredMgr = null; }

    // ---- E6 parallelDepthMaps ----

    private static final java.util.WeakHashMap<Object, java.util.Set<String>> CLAIMED = new java.util.WeakHashMap<>();

    /** True for the first task to claim this tileset name for these textures: two tasks never decode the same file. */
    static boolean claim(Object textures, String name) {
        synchronized (CLAIMED) { return CLAIMED.computeIfAbsent(textures, k -> new java.util.HashSet<>()).add(name); }
    }

    static void forgetClaims(Object textures) { synchronized (CLAIMED) { CLAIMED.remove(textures); } }

    private static final class Depth {
        final java.lang.invoke.VarHandle tilesets;
        final java.lang.invoke.MethodHandle rows, make, exists, load;
        Depth() throws Exception {
            var lt = Game.lookup(zombie.tileDepth.TileDepthTextures.class);
            var ls = Game.lookup(zombie.tileDepth.TilesetDepthTexture.class);
            tilesets = lt.findVarHandle(zombie.tileDepth.TileDepthTextures.class, "tilesets", java.util.HashMap.class);
            rows = lt.findVirtual(zombie.tileDepth.TileDepthTextures.class, "getTilesetRows", java.lang.invoke.MethodType.methodType(int.class, String.class, boolean.class));
            make = ls.findConstructor(zombie.tileDepth.TilesetDepthTexture.class, java.lang.invoke.MethodType.methodType(void.class, zombie.tileDepth.TileDepthTextures.class, String.class, int.class, int.class, boolean.class));
            exists = ls.findVirtual(zombie.tileDepth.TilesetDepthTexture.class, "fileExists", java.lang.invoke.MethodType.methodType(boolean.class));
            load = ls.findVirtual(zombie.tileDepth.TilesetDepthTexture.class, "load", java.lang.invoke.MethodType.methodType(void.class));
        }
    }

    private static volatile Depth depth;

    /**
     * TileDepthTextures.LoadTask.call: stock decodes each DEPTH_*.png inside a lock on the textures; here the lookup and the construction are
     * under the lock, the decode (TilesetDepthTexture.load) is outside it, and the map put is under it again. Same set of tilesets.
     */
    @SuppressWarnings("unchecked")
    public static void depthTask(Object textures, String fileName) throws Throwable {
        Depth d = depth;
        if (d == null) depth = d = new Depth();
        String name = fileName.replaceFirst("DEPTH_", "").replace(".png", "");
        if (!claim(textures, name)) return;
        Object ts;
        boolean exists;
        synchronized (textures) {
            if (((java.util.HashMap<String, Object>) d.tilesets.get((zombie.tileDepth.TileDepthTextures) textures)).get(name) != null) return;
            int rows = (int) d.rows.invoke((zombie.tileDepth.TileDepthTextures) textures, name, true);
            if (rows == 0) return;
            ts = d.make.invoke((zombie.tileDepth.TileDepthTextures) textures, name, 8, rows, true);
            exists = (boolean) d.exists.invoke((zombie.tileDepth.TilesetDepthTexture) ts);
        }
        if (exists) {
            try { d.load.invoke((zombie.tileDepth.TilesetDepthTexture) ts); }
            catch (Exception e) { zombie.core.logger.ExceptionLogger.logException(e); }
        }
        synchronized (textures) { ((java.util.HashMap<String, Object>) d.tilesets.get((zombie.tileDepth.TileDepthTextures) textures)).put(name, ts); }
    }

    // ---- E2 earlyModels, E3 preloadAnimSets ----

    /** Set when the GetAnimationSet lock rewrite applied: the preload thread only runs with it. */
    static volatile boolean animLocked;

    static final String[] ANIM_SETS = {"player", "zombie", "player-vehicle", "zombie-crawler"};
    private static Thread animThread;

    /** The GameWindow.initShared hook (after SpriteModelManager.init): ModelManager.create now, and the animation sets when preloadAnimSets is on. */
    public static void earlyModels() {
        pumpPause(true);   // create() pumps the file system on this thread
        try {
            zombie.core.skinnedmodel.ModelManager.instance.create();   // create() returns at once when it already ran, so enter()'s own call is a no-op
            if (Settings.flag("preloadAnimSets")) startAnimSets();
        } catch (Throwable t) {
            Log.say("early models: " + t);
        } finally {
            pumpPause(false);
        }
    }

    /** Parses the four animation-set trees on a daemon thread (a second call does nothing). */
    public static void startAnimSets() {
        if (!animLocked) return;
        startAnimSets(name -> zombie.core.skinnedmodel.advancedanimation.AnimationSet.GetAnimationSet(name, false));
    }

    static synchronized void startAnimSets(java.util.function.Consumer<String> load) {
        if (animThread != null) return;
        Thread t = Threads.daemon(() -> {
            long t0 = System.nanoTime();
            for (String n : ANIM_SETS) {
                try { load.accept(n); } catch (Throwable e) { Log.say("preload anim set " + n + ": " + e); }
            }
            Log.say("preload anim sets: " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        }, "PZButter-animset-preload");
        animThread = t;
        t.start();
    }

    /** GameLoadingState.enter: wait for the preload so the loader never reads a half-filled cache. Returns at once when none was started. */
    public static void joinAnimSets() {
        Thread t;
        synchronized (BootFast.class) { t = animThread; }
        if (t == null) return;
        long t0 = System.nanoTime();
        try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        Log.say("preload anim sets: waited " + (System.nanoTime() - t0) / 1_000_000 + " ms");
    }

    private static Thread animalThread;

    /** The animation sets of the animal definitions, in definition order, without the four ANIM_SETS. */
    static java.util.List<String> animalSets(java.util.Collection<zombie.characters.animals.AnimalDefinitions> defs) {
        var names = new java.util.LinkedHashSet<String>();
        if (defs != null) for (var d : defs) if (d != null && d.animset != null && !d.animset.isEmpty()) names.add(d.animset);
        for (String core : ANIM_SETS) names.remove(core);
        return new java.util.ArrayList<>(names);
    }

    /** After the game's own AnimalDefinitions.loadAnimalDefinitions. Never starts that load: it reads Lua. */
    public static void startAnimalSets() {
        if (!animLocked || !Settings.flag("preloadAnimSets")) return;
        var defs = zombie.characters.animals.AnimalDefinitions.animalDefs;
        if (defs != null) startAnimalSets(animalSets(defs.values()),
            name -> zombie.core.skinnedmodel.advancedanimation.AnimationSet.GetAnimationSet(name, false));
    }

    static synchronized void startAnimalSets(java.util.List<String> names, java.util.function.Consumer<String> load) {
        if (animalThread != null || names.isEmpty()) return;
        Thread t = Threads.daemon(() -> {
            long t0 = System.nanoTime();
            for (String n : names) {
                try { load.accept(n); } catch (Throwable e) { Log.say("preload anim set " + n + ": " + e); }
            }
            Log.say("preload anim sets: animals " + names.size() + " in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        }, "PZButter-animal-animset-preload");
        animalThread = t;
        t.start();
    }

    /** GameLoadingState.exit: no animal parse may hold the GetAnimationSet lock once play starts. */
    public static void joinAnimalSets() {
        Thread t;
        synchronized (BootFast.class) { t = animalThread; }
        if (t == null || !t.isAlive()) return;
        long t0 = System.nanoTime();
        try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        Log.say("preload anim sets: animals waited " + (System.nanoTime() - t0) / 1_000_000 + " ms");
    }

    static synchronized void resetAnimSets() { animThread = null; animalThread = null; }

    // ---- E1 bootPump ----

    private static final Object PUMP_LOCK = new Object();
    private static volatile boolean pumpOn, pumpPaused;
    private static volatile Thread pumpThread;
    private static volatile long pumpStartNs, pumpCalls, pumpThrows;
    private static volatile Runnable pumpTask;
    private static volatile java.util.function.BooleanSupplier pumpWork = () -> false;
    static long pumpSleepMs = 3;

    /**
     * A daemon thread calls the file system's updateAsyncTransactions every 3 ms from GameWindow.init until the main thread's own pumping starts
     * (mainThreadStart), so queued texture pages and animations decode during the boot instead of waiting for the first frame. The first three
     * throwables are logged, the rest counted. One call at a time (the pause and the main thread's own pumping wait for a call in flight).
     */
    public static void pumpStart(Runnable updateAsyncTransactions, java.util.function.BooleanSupplier hasWork) {
        synchronized (PUMP_LOCK) {
            if (pumpThread != null) return;
            pumpTask = updateAsyncTransactions;
            pumpWork = hasWork;
            pumpCalls = 0; pumpThrows = 0; pumpPaused = false; pumpOn = true;
            pumpStartNs = System.nanoTime();
            pumpDone.drainPermits();
            FileKnobs.pumping = true;
            Thread t = Threads.daemon(BootFast::pumpLoop, "PZButter-boot-pump");
            pumpThread = t;
            t.start();
        }
    }

    private static void pumpLoop() {
        while (pumpOn) {
            synchronized (PUMP_LOCK) {
                if (pumpOn && !pumpPaused) {
                    try { pumpTask.run(); pumpCalls++; }
                    catch (Throwable t) { if (++pumpThrows <= 3) Log.say("boot pump: " + t); }
                }
            }
            // until a file task finishes; the timeout covers work that no task of the pool announces
            try { if (pumpDone.tryAcquire(pumpSleepMs, java.util.concurrent.TimeUnit.MILLISECONDS)) pumpDone.drainPermits(); }
            catch (InterruptedException e) { return; }
        }
    }

    private static final java.util.concurrent.Semaphore pumpDone = new java.util.concurrent.Semaphore(0);

    /** In place of FileSystemImpl's executor.submit: while the pump runs, a finished task wakes it. */
    public static java.util.concurrent.Future<?> submit(java.util.concurrent.ExecutorService pool, Runnable task) {
        if (!pumpOn) return pool.submit(task);
        return pool.submit(() -> {
            try { task.run(); }
            finally { pumpDone.release(); }
        });
    }

    /** bootFileThreads: -1 is cores - 6, at least 2; 0 leaves the pool alone. */
    static int bootThreads(int raw, int cores) { return raw < 0 ? Math.max(2, cores - 6) : raw; }

    /** Whether the pump is paused now (by a boot step that pumps the file system itself). */
    public static boolean pumpPaused() { return pumpPaused; }

    /** While paused (the main thread loads fonts) no call is in flight when this returns. */
    public static void pumpPause(boolean paused) {
        pumpPaused = paused;
        if (paused) synchronized (PUMP_LOCK) { /* waits for a call in flight */ }
    }

    /** Idempotent. Stops the thread (waiting for a call in flight) and logs what it did. */
    public static void pumpStop() {
        Thread t;
        synchronized (PUMP_LOCK) {
            t = pumpThread;
            if (t == null) return;
            pumpOn = false;
            pumpThread = null;
            FileKnobs.pumping = false;
        }
        try { FileKnobs.bootPool(0); } catch (Throwable e) { FileKnobs.guard.fail(e); }
        t.interrupt();
        try { t.join(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        boolean work;
        try { work = pumpWork.getAsBoolean(); } catch (Throwable e) { work = false; }
        Log.say("boot pump: " + pumpCalls + " calls, " + pumpThrows + " failed, " + (System.nanoTime() - pumpStartNs) / 1_000_000 + " ms, work " + (work ? "remains" : "done"));
    }

    /** The GameWindow.init hook: the real file system. */
    public static void pumpStartNow() {
        try {
            FileKnobs.bootPool(bootThreads(Settings.num("bootFileThreads"), Runtime.getRuntime().availableProcessors()));
            pumpStart(() -> { var fs = zombie.GameWindow.fileSystem; if (fs != null) fs.updateAsyncTransactions(); },
                () -> { var fs = zombie.GameWindow.fileSystem; return fs != null && fs.hasWork(); });
        } catch (Throwable t) {
            Log.say("boot pump: not started: " + t);
        }
    }

    // ---- E17 noIntroWait, E18 noClickToStart ----

    static volatile boolean noIntro, noClick;

    static void init() {
        TextureCap.init();
        noIntro = Settings.flag("noIntroWait");
        noClick = Settings.flag("noClickToStart");
        fastRejoin = Settings.flag("fastRejoin");
        noLoad = Settings.flag("noLoadingScreen");
        prewarmPerFrame = 2;
        prewarmDelay = 60;
        resetPrewarm();
    }

    private static boolean multiplayer() { return mp.getAsBoolean(); }

    /** True on a multiplayer client or server, or when that cannot be read. A test seam: the game's network classes do not initialise headless. */
    static java.util.function.BooleanSupplier mp = () -> {
        try { return zombie.network.GameClient.client || zombie.network.GameServer.server; } catch (Throwable t) { return true; }
    };

    /** GameLoadingState.render's prompt gate reads "newGame": with noIntroWait a loaded new game counts as a continued one (single player). */
    public static boolean introGate(boolean newGame) {
        return newGame && !(noIntro && !multiplayer());
    }

    /**
     * GameLoadingState.update, after loading is done, the streamer is idle and the animations are loaded: continue into the world without
     * the click. The same conditions as the click prompt: not a new game, or the 33 s intro is over, or a tutorial, or noIntroWait.
     */
    static boolean autoContinue(boolean enabled, boolean playerCreated, boolean newGame, float introTime, boolean tutorial, boolean noIntroWait, boolean mp) {
        return enabled && !mp && playerCreated && (!newGame || introTime >= 33.0f || tutorial || noIntroWait);
    }

    public static boolean autoContinueNow(boolean playerCreated, boolean newGame, float introTime, boolean tutorial) {
        boolean mp = multiplayer();
        if (fastRejoin && mp && !escHeld.getAsBoolean()) return autoContinue(true, playerCreated, newGame, introTime, tutorial, noIntro, false);   // C-353
        return autoContinue(noClick, playerCreated, newGame, introTime, tutorial, noIntro, mp);
    }

    /** C-353 fastRejoin: the same early continue on a multiplayer client; holding Esc as the prompt comes up keeps the click prompt. */
    static volatile boolean fastRejoin;
    static java.util.function.BooleanSupplier escHeld = () -> zombie.input.GameKeyboard.isKeyDownRaw(org.lwjglx.input.Keyboard.KEY_ESCAPE);

    // ---- Plan 32 logoSkip ----

    static final Guard logoGuard = new Guard("logoSkip");
    private static boolean logoChecked;

    /** TISLogoState's stage where a click ends the state: its alpha starts at 0, so the first update reports Continue. */
    static final int LOGO_END = 3;

    /** The stage after enter(): the end stage when the key is on, else what the game set. */
    static int logoStage(boolean on, int stage) { return on ? LOGO_END : stage; }

    /** TISLogoState.enter exit: the studio logos and the attribution screen are skipped. */
    @Guarded("logoGuard")
    public static void skipLogos(Object state) {
        if (!logoChecked) { logoChecked = true; logoGuard.arm(); }
        if (!logoGuard.on || !(state instanceof zombie.gameStates.TISLogoState s)) return;
        s.stage = logoStage(true, s.stage);
    }

    /** TISLogoState.render: true (skip the draw) while logoSkip is on. */
    public static boolean logoDrawSkipped(Object state) {
        try { return logoGuard.on && state instanceof zombie.gameStates.TISLogoState; } catch (Throwable t) { return false; }
    }

    // ---- E9 packIndex ----

    /** The end offset of each page of one version-0 texture pack, kept in <cache>/packs/<pack>.idx (magic, version, size, mtime, entries). */
    static final class PackIndex {
        static final int MAGIC = 0x505A4249, FORMAT = 1;
        final java.nio.file.Path file;
        final long size, mtime;
        final java.util.HashMap<Long, Long> ends = new java.util.HashMap<>();
        boolean dirty;

        PackIndex(java.nio.file.Path file, long size, long mtime) { this.file = file; this.size = size; this.mtime = mtime; }

        /** The index for this pack file: empty when there is none, it is corrupt, or the pack's size or mtime changed. */
        static PackIndex open(java.nio.file.Path idx, long size, long mtime) {
            PackIndex p = new PackIndex(idx, size, mtime);
            try {
                byte[] b = java.nio.file.Files.readAllBytes(idx);
                var in = java.nio.ByteBuffer.wrap(b);
                if (in.getInt() != MAGIC || in.getInt() != FORMAT || in.getLong() != size || in.getLong() != mtime) { p.dirty = true; return p; }
                int n = in.getInt();
                if (n < 0 || in.remaining() != n * 16L) { p.dirty = true; return p; }
                for (int i = 0; i < n; i++) { long s = in.getLong(), e = in.getLong(); if (e <= s || e > size) { p.ends.clear(); p.dirty = true; return p; } p.ends.put(s, e); }
            } catch (java.nio.file.NoSuchFileException e) {
                // first boot: nothing yet
            } catch (Exception e) {
                p.ends.clear();
                p.dirty = true;
            }
            return p;
        }

        long endOf(long start) { Long e = ends.get(start); return e == null ? -1 : e; }

        void record(long start, long end) { Long old = ends.put(start, end); if (old == null || old != end) dirty = true; }

        void saveIfDirty() {
            if (!dirty) return;
            try {
                java.nio.file.Files.createDirectories(file.getParent());
                var out = java.nio.ByteBuffer.allocate(28 + ends.size() * 16);
                out.putInt(MAGIC).putInt(FORMAT).putLong(size).putLong(mtime).putInt(ends.size());
                for (var e : new java.util.TreeMap<>(ends).entrySet()) out.putLong(e.getKey()).putLong(e.getValue());
                java.nio.file.Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                java.nio.file.Files.write(tmp, out.array());
                java.nio.file.Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                dirty = false;
            } catch (Exception e) {
                // the index is an optimisation only
            }
        }
    }

    private static final java.util.HashMap<String, PackIndex> PACKS = new java.util.HashMap<>();
    /** Where the packs' index files live. A test seam. */
    static java.util.function.Supplier<java.nio.file.Path> packDir = () -> CacheDir.of("packs");

    private static synchronized PackIndex pack(String filename) {
        PackIndex p = PACKS.get(filename);
        if (p == null) {
            java.io.File f = new java.io.File(filename);
            java.nio.file.Path dir = packDir.get();
            p = dir == null ? new PackIndex(java.nio.file.Path.of(filename + ".idx"), -1, -1) : PackIndex.open(dir.resolve(Long.toHexString(CacheDir.hash64(f.getAbsolutePath(), 0x6A09E667F3BCC908L)) + "-" + f.getName() + ".idx"), f.length(), f.lastModified());
            if (dir == null) p.dirty = false;
            PACKS.put(filename, p);
        }
        return p;
    }

    /** TexturePackDevice.readPage (version 0): the recorded end of the page that starts here, or -1 (scan). */
    public static synchronized long packEnd(String filename, long start) {
        try { PackIndex p = pack(filename); return p.size < 0 ? -1 : p.endOf(start); } catch (Throwable t) { return -1; }
    }

    /** After a page was scanned: remember where it ended (version-0 packs only). */
    public static synchronized void packRecord(String filename, int version, long start, long end) {
        if (version != 0) return;
        try { PackIndex p = pack(filename); if (p.size >= 0) p.record(start, end); } catch (Throwable t) { /* optimisation only */ }
    }

    /** initMetaData done: write the index if anything changed. */
    public static synchronized void packSave(String filename) {
        try { PackIndex p = PACKS.get(filename); if (p != null) p.saveIfDirty(); } catch (Throwable t) { /* optimisation only */ }
    }

    // ---- E7 depthMapFast ----

    private static final ThreadLocal<int[]> ROW = ThreadLocal.withInitial(() -> new int[0]);

    /**
     * TileDepthTexture.load's pixel loop: out[x + y * w] = -1 for alpha 0, else blue / 255, from the RGBA page; a row is read as one 32-bit word
     * per pixel (little endian) and converted without a branch (R5 variant round: about 25% faster than one bulk byte get per row, same output).
     * Returns true when every pixel was transparent (the tile's empty flag). Index of pixel (x, y): (top + y) * stride + (left + x) * 4.
     */
    public static boolean depthTile(ByteBuffer rgba, int stride, int left, int top, int w, int h, float[] out) {
        ByteBuffer d = rgba.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int[] row = ROW.get();
        if (row.length < w) { row = new int[w]; ROW.set(row); }
        int acc = 0;
        for (int y = 0; y < h; y++) {
            int o = (top + y) * stride + left * 4;
            for (int x = 0; x < w; x++) row[x] = d.getInt(o + (x << 2));
            int base = y * w;
            for (int x = 0; x < w; x++) {
                int v = row[x];
                int al = v >>> 24;
                int m = (al - 1) >> 31;   // -1 when alpha == 0, else 0
                int fb = Float.floatToRawIntBits(((v >>> 16) & 255) / 255.0f);
                out[base + x] = Float.intBitsToFloat((fb & ~m) | (0xBF800000 & m));   // -1.0f bits when alpha == 0
                acc |= al;
            }
        }
        return acc == 0;
    }

    // ---- E8 pngPaethFast ----

    private static int predict(int a, int b, int c) {
        int p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
        return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
    }

    /** PNGDecoder.unfilterPaeth for four bytes per pixel: cur[i] += paeth(left, up, up-left), the left and up-left kept in locals. */
    public static void paeth4(byte[] cur, byte[] prev, int len) {
        for (int i = 1; i <= 4; i++) cur[i] = (byte) (cur[i] + prev[i]);   // stock throws on a row shorter than 5 too
        int a0 = 0, a1 = 0, a2 = 0, a3 = 0, c0 = 0, c1 = 0, c2 = 0, c3 = 0;
        if (len > 4) { a0 = cur[1] & 255; a1 = cur[2] & 255; a2 = cur[3] & 255; a3 = cur[4] & 255; c0 = prev[1] & 255; c1 = prev[2] & 255; c2 = prev[3] & 255; c3 = prev[4] & 255; }
        int i = 5;
        for (; i + 3 < len; i += 4) {
            int b0 = prev[i] & 255, b1 = prev[i + 1] & 255, b2 = prev[i + 2] & 255, b3 = prev[i + 3] & 255;
            a0 = (cur[i] + predict(a0, b0, c0)) & 255; cur[i] = (byte) a0;
            a1 = (cur[i + 1] + predict(a1, b1, c1)) & 255; cur[i + 1] = (byte) a1;
            a2 = (cur[i + 2] + predict(a2, b2, c2)) & 255; cur[i + 2] = (byte) a2;
            a3 = (cur[i + 3] + predict(a3, b3, c3)) & 255; cur[i + 3] = (byte) a3;
            c0 = b0; c1 = b1; c2 = b2; c3 = b3;
        }
        for (; i < len; i++) {   // a partial last pixel
            int a = cur[i - 4] & 255, b = prev[i] & 255, c = prev[i - 4] & 255;
            cur[i] = (byte) (cur[i] + predict(a, b, c));
        }
    }

    private static final class Lut { byte[] palCopy, alphaCopy; int[] rgba; boolean[] ok; }

    private static final ThreadLocal<Lut> LUT = ThreadLocal.withInitial(Lut::new);
    private static final ThreadLocal<byte[]> LINE = ThreadLocal.withInitial(() -> new byte[0]);

    /**
     * PNGDecoder.copyPALtoRGBA: the line's palette indices become RGBA bytes, from a 256-entry table of the (fixed per image) palette, put
     * in one bulk call. alpha null = opaque. false: an index the palette or its alpha table does not cover (stock throws there): nothing written.
     */
    public static boolean palToRgba(ByteBuffer out, byte[] cur, byte[] pal, byte[] alpha) {
        Lut l = LUT.get();
        if (l.rgba == null || !java.util.Arrays.equals(l.palCopy, pal) || !java.util.Arrays.equals(l.alphaCopy, alpha)) {   // the arrays may be reused for the next image
            l.palCopy = pal.clone(); l.alphaCopy = alpha == null ? null : alpha.clone(); l.rgba = new int[256]; l.ok = new boolean[256];
            for (int i = 0; i < 256; i++) {
                boolean ok = i * 3 + 2 < pal.length && (alpha == null || i < alpha.length);
                l.ok[i] = ok;
                if (ok) l.rgba[i] = (pal[i * 3] & 255) << 24 | (pal[i * 3 + 1] & 255) << 16 | (pal[i * 3 + 2] & 255) << 8 | (alpha == null ? 255 : alpha[i] & 255);
            }
        }
        int n = cur.length - 1;
        if (n <= 0) return true;
        byte[] line = LINE.get();
        if (line.length < n * 4) LINE.set(line = new byte[n * 4]);
        for (int i = 0; i < n; i++) {
            int idx = cur[i + 1] & 255;
            if (!l.ok[idx]) return false;
            int v = l.rgba[idx];
            line[4 * i] = (byte) (v >>> 24); line[4 * i + 1] = (byte) (v >>> 16); line[4 * i + 2] = (byte) (v >>> 8); line[4 * i + 3] = (byte) v;
        }
        out.put(line, 0, n * 4);
        return true;
    }
}
