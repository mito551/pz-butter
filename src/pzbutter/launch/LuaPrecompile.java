package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.ByteBuffer;

/** E11 luaPrecompile (split from BootFast and BootRewrites, C-442). */
public final class LuaPrecompile {
    private LuaPrecompile() {}

    static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.Future<se.krka.kahlua.vm.Prototype>> PRE = new java.util.concurrent.ConcurrentHashMap<>();

    static java.util.concurrent.ExecutorService prePool;

    static final java.util.concurrent.atomic.AtomicInteger preHits = new java.util.concurrent.atomic.AtomicInteger(), preMisses = new java.util.concurrent.atomic.AtomicInteger();

    private static final long H1_INIT = 0xcbf29ce484222325L ^ (0x9E3779B97F4A7C15L * 0x9E3779B97F4A7C15L);
    private static final long H2_INIT = 0xcbf29ce484222325L ^ (0xC2B2AE3D27D4EB4FL * 0x9E3779B97F4A7C15L);
    private static final ThreadLocal<char[]> READ_SCRATCH = ThreadLocal.withInitial(() -> new char[16384]);
    private static final ThreadLocal<byte[]> BYTE_SCRATCH = ThreadLocal.withInitial(() -> new byte[32768]);

    /** Chunk name, length and two 64-bit hashes over the characters (single-pass FNV-1a, exact match with CacheDir.hash64). */
    static String preKey(String name, char[] text, int len) {
        long h1 = H1_INIT, h2 = H2_INIT;
        for (int i = 0; i < len; i++) {
            char c = text[i];
            h1 = (h1 ^ c) * 0x100000001b3L;
            h2 = (h2 ^ c) * 0x100000001b3L;
        }
        return finishKey(name, len, h1, h2);
    }

    private static String finishKey(String name, int len, long h1, long h2) {
        h1 ^= h1 >>> 32; h1 *= 0x9E3779B97F4A7C15L; h1 ^= h1 >>> 29;
        h2 ^= h2 >>> 32; h2 *= 0x9E3779B97F4A7C15L; h2 ^= h2 >>> 29;
        return name + '\u0001' + len + '\u0001' + h1 + '\u0001' + h2;
    }

    /**
     * Reads a Lua file into thread-local buffers and computes preKey in a single fused ASCII pass
     * (zero InputStreamReader/StreamDecoder/String allocations on >99% of Lua files; UTF-8 fallback if any byte < 0).
     */
    static String readFileAndKey(java.io.File f, char[][] outChars, int[] outLen) throws java.io.IOException {
        byte[] b = BYTE_SCRATCH.get();
        int n = 0;
        try (var in = new java.io.FileInputStream(f)) {
            for (int r; (r = in.read(b, n, b.length - n)) >= 0; ) {
                n += r;
                if (n == b.length) {
                    b = java.util.Arrays.copyOf(b, b.length * 2);
                    if (b.length <= (1 << 20)) BYTE_SCRATCH.set(b);
                }
            }
        }
        char[] c = READ_SCRATCH.get();
        if (c.length < n) {
            c = new char[Math.max(n, c.length * 2)];
            if (c.length <= (1 << 20)) READ_SCRATCH.set(c);
        }
        long h1 = H1_INIT, h2 = H2_INIT;
        int i = 0;
        for (; i < n; i++) {
            int v = b[i];
            if (v < 0) break;
            c[i] = (char) v;
            h1 = (h1 ^ v) * 0x100000001b3L;
            h2 = (h2 ^ v) * 0x100000001b3L;
        }
        if (i == n) {
            outChars[0] = c;
            outLen[0] = n;
            return finishKey(f.getName(), n, h1, h2);
        }
        String decoded = new String(b, 0, n, java.nio.charset.StandardCharsets.UTF_8);
        int dl = decoded.length();
        if (c.length < dl) {
            c = new char[Math.max(dl, c.length * 2)];
            if (c.length <= (1 << 20)) READ_SCRATCH.set(c);
        }
        decoded.getChars(0, dl, c, 0);
        outChars[0] = c;
        outLen[0] = dl;
        return preKey(f.getName(), c, dl);
    }

    /** Compiles the characters as the game does: the first character read, the rest streamed into LexState.compile. */
    static se.krka.kahlua.vm.Prototype preCompile(char[] text, int len, String name, String src, Object origin) throws java.io.IOException {
        return GameCompat.compile(new java.io.CharArrayReader(text, 0, len), name, src, origin);
    }

    static char[] readAll(java.io.Reader r, int[] len) throws java.io.IOException {
        char[] buf = READ_SCRATCH.get();
        int n = 0;
        for (int c; (c = r.read(buf, n, buf.length - n)) >= 0; ) {
            n += c;
            if (n == buf.length) {
                buf = java.util.Arrays.copyOf(buf, buf.length * 2);
                if (buf.length <= (1 << 20)) READ_SCRATCH.set(buf);
            }
        }
        len[0] = n;
        return buf;
    }

    /** Submits one compile job per file (the pool is max(1, cores - 2) daemon threads, one priority below normal). */
    static void precompileFiles(java.util.List<java.io.File> files) {
        java.util.concurrent.ExecutorService pool;
        synchronized (PRE) {
            if (prePool == null || prePool.isShutdown()) {
                int n = Math.max(1, Runtime.getRuntime().availableProcessors() - 2);
                prePool = Threads.daemonPool(n, "PZButter-lua-precompile", Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
            }
            pool = prePool;
        }
        for (java.io.File f : files) {
            pool.execute(() -> precompileOne(f));
        }
    }

    /** Reads directly into thread-local byte[]/char[] in a fused ASCII+hash pass and publishes the Future BEFORE compiling so main joins in-flight compiles. */
    private static void precompileOne(java.io.File f) {
        String key = null;
        java.util.concurrent.CompletableFuture<se.krka.kahlua.vm.Prototype> cf = null;
        try {
            char[][] chars = new char[1][];
            int[] len = new int[1];
            key = readFileAndKey(f, chars, len);
            String name = f.getName();
            cf = new java.util.concurrent.CompletableFuture<>();
            if (PRE.putIfAbsent(key, cf) != null) return;   // already queued or compiled
            se.krka.kahlua.vm.Prototype baked = LuaBundle.Index.loadAndBind(key, null, LuaJit.guard.on);
            se.krka.kahlua.vm.Prototype p = baked != null ? baked : preCompile(chars[0], len[0], name, null, null);
            if (p != null) {
                if (baked == null && LuaBake.wanted()) LuaBake.recordFile(key, p);
                cf.complete(p);
            } else {
                PRE.remove(key, cf);
                cf.complete(null);
            }
        } catch (Throwable t) {
            if (key != null && cf != null) { PRE.remove(key, cf); cf.complete(null); }   // a file that does not compile is left to the game
        }
    }

    static final java.util.concurrent.ConcurrentHashMap<java.io.File, String> PRE_KEYS = new java.util.concurrent.ConcurrentHashMap<>();

    static void preSubmit(java.io.File f, java.util.concurrent.FutureTask<se.krka.kahlua.vm.Prototype> task) {
        prePool.execute(() -> {
            task.run();
            try {
                se.krka.kahlua.vm.Prototype p = task.get();
                String k = PRE_KEYS.remove(f);
                if (k != null && p != null) PRE.put(k, java.util.concurrent.CompletableFuture.completedFuture(p));
            } catch (Throwable t) {
                PRE_KEYS.remove(f);
            }
        });
    }

    /** LuaCompiler.loadis(Reader, name, src, env, origin), before 42.23 without the origin (then null here): the cached prototype for these characters, or the same compile the game does. */
    public static se.krka.kahlua.vm.LuaClosure precompiledLoad(java.io.Reader r, String name, String src, se.krka.kahlua.vm.KahluaTable env, Object origin) throws java.io.IOException {
        int[] len = new int[1];
        char[] text = readAll(r, len);
        String key = preKey(name, text, len[0]);
        se.krka.kahlua.vm.Prototype p = null;
        try {
            var f = PRE.remove(key);
            if (f != null) { p = f.get(); preHits.incrementAndGet(); }
        } catch (Throwable t) { p = null; }
        if (p == null) {
            p = LuaBundle.Index.loadAndBind(key, origin, LuaJit.guard.on);
            if (p != null) {
                preHits.incrementAndGet();
                return new se.krka.kahlua.vm.LuaClosure(p, env);
            }
            preMisses.incrementAndGet();
            p = preCompile(text, len[0], name, src, origin);
            if (p != null && LuaBake.wanted()) LuaBake.recordFile(key, p);
        } else {
            GameCompat.stamp(p, origin);
        }
        return new se.krka.kahlua.vm.LuaClosure(p, env);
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

    static void collect(java.io.File dir, boolean objectsOnly, java.util.List<java.io.File> out) {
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

    static void start(boolean server) {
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

    static boolean statsScheduled;

    /** One line with the precompile and clip-cache counters, 90 s after the boot work started; then releases unused Prototypes and pool threads. */
    static synchronized void logStatsLater() {
        if (statsScheduled) return;
        statsScheduled = true;
        Thread t = Threads.daemon(() -> {
            try { Thread.sleep(90_000); } catch (InterruptedException e) { return; }
            Log.say("boot caches: lua precompile " + precompileStats() + "; anim clips " + ClipCache.clipStats());
            synchronized (PRE) {
                PRE.clear();
                PRE_KEYS.clear();
                if (prePool != null) { prePool.shutdown(); prePool = null; }
            }
        }, "PZButter-boot-stats");
        t.start();
    }

    static String precompileStats() { return preHits + " hits, " + preMisses + " misses, " + PRE.size() + " unused"; }

    static void resetPrecompile() { PRE.clear(); preHits.set(0); preMisses.set(0); PRE_KEYS.clear(); }

    static final String LUACOMP = "se/krka/kahlua/luaj/compiler/LuaCompiler";

    /** E11 luaPrecompile (1/2): the private loadis(Reader, name, src, env, origin) is LuaPrecompile.precompiledLoad (before 42.23 there is no trailing ChunkOrigin). */
    static byte[] precompileLoad(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(LUACOMP)) return pzbutter.Miss.because("LuaPrecompile.precompileLoad: !m.thisClass().asInternalName().equals(LUACOMP)");
        ClassDesc bf = ClassDesc.of("pzbutter.LuaPrecompile"), rd = ClassDesc.of("java.io.Reader"), tab = ClassDesc.of("se.krka.kahlua.vm.KahluaTable"), clo = ClassDesc.of("se.krka.kahlua.vm.LuaClosure");
        String head = "(Ljava/io/Reader;Ljava/lang/String;Ljava/lang/String;Lse/krka/kahlua/vm/KahluaTable;", ret = ")Lse/krka/kahlua/vm/LuaClosure;", with = head + "Lse/krka/kahlua/vm/ChunkOrigin;" + ret;
        boolean origin = Rewrites.method(m, "loadis", with) != null;
        return FastTransform.replaceBody(m, loader, "loadis", origin ? with : head + ret, cb -> {
            cb.aload(0).aload(1).aload(2).aload(3);
            if (origin) cb.aload(4); else cb.aconst_null();
            cb.invokestatic(bf, "precompiledLoad", MethodTypeDesc.of(clo, rd, ConstantDescs.CD_String, ConstantDescs.CD_String, tab, ConstantDescs.CD_Object)).areturn();
        });
    }

    /** E11 (2/2): GameWindow.init starts the compile jobs right after loadModPackFiles. */
    static byte[] precompileStart(byte[] classFile, ClassLoader loader) {
        return Edit.in(classFile, loader, Rewrites.GW, "init()V", Edit.at(1, Edit.call("zombie/ZomboidFileSystem", "loadModPackFiles", null),
            (cb, e, _) -> cb.with(e).invokestatic(ClassDesc.of("pzbutter.LuaPrecompile"), "precompileStart", MethodTypeDesc.of(ConstantDescs.CD_void))));
    }

    static final String GS = "zombie/network/GameServer";

    /** server-lua-precompiler: GameServer.doMinimumInit starts the compile jobs right after ZomboidFileSystem.loadMods(List). */
    static byte[] precompileStartServer(byte[] classFile, ClassLoader loader) {
        return Edit.in(classFile, loader, GS, "doMinimumInit()V", Edit.at(1, Edit.call("zombie/ZomboidFileSystem", "loadMods", null),
            (cb, e, _) -> cb.with(e).invokestatic(ClassDesc.of("pzbutter.LuaPrecompile"), "precompileStartServer", MethodTypeDesc.of(ConstantDescs.CD_void))));
    }
}
