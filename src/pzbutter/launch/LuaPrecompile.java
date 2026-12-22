package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E11 luaPrecompile (split from BootFast and BootRewrites, C-442). */
public final class LuaPrecompile {
    private LuaPrecompile() {}

    static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.Future<se.krka.kahlua.vm.Prototype>> PRE = new java.util.concurrent.ConcurrentHashMap<>();

    static java.util.concurrent.ExecutorService prePool;

    static final java.util.concurrent.atomic.AtomicInteger preHits = new java.util.concurrent.atomic.AtomicInteger(), preMisses = new java.util.concurrent.atomic.AtomicInteger();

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

    static final java.util.concurrent.ConcurrentHashMap<java.io.File, String> PRE_KEYS = new java.util.concurrent.ConcurrentHashMap<>();

    static void preSubmit(java.io.File f, java.util.concurrent.FutureTask<se.krka.kahlua.vm.Prototype> task) {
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

    /** One line with the precompile and clip-cache counters, 90 s after the boot work started. */
    static synchronized void logStatsLater() {
        if (statsScheduled) return;
        statsScheduled = true;
        Thread t = Threads.daemon(() -> {
            try { Thread.sleep(90_000); } catch (InterruptedException e) { return; }
            Log.say("boot caches: lua precompile " + precompileStats() + "; anim clips " + ClipCache.clipStats());
        }, "PZButter-boot-stats");
        t.start();
    }

    static String precompileStats() { return preHits + " hits, " + preMisses + " misses, " + PRE.size() + " unused"; }

    static void resetPrecompile() { PRE.clear(); preHits.set(0); preMisses.set(0); PRE_KEYS.clear(); }

    static final String LUACOMP = "se/krka/kahlua/luaj/compiler/LuaCompiler";

    /** E11 luaPrecompile (1/2): the private loadis(Reader, name, src, env, origin) is LuaPrecompile.precompiledLoad (42.23: the trailing ChunkOrigin). */
    static byte[] precompileLoad(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(LUACOMP)) return pzbutter.Miss.because("LuaPrecompile.precompileLoad: !m.thisClass().asInternalName().equals(LUACOMP)");
        ClassDesc bf = ClassDesc.of("pzbutter.LuaPrecompile"), rd = ClassDesc.of("java.io.Reader"), tab = ClassDesc.of("se.krka.kahlua.vm.KahluaTable"), clo = ClassDesc.of("se.krka.kahlua.vm.LuaClosure");
        return FastTransform.replaceBody(m, loader, "loadis", "(Ljava/io/Reader;Ljava/lang/String;Ljava/lang/String;Lse/krka/kahlua/vm/KahluaTable;Lse/krka/kahlua/vm/ChunkOrigin;)Lse/krka/kahlua/vm/LuaClosure;", cb -> cb
            .aload(0).aload(1).aload(2).aload(3).aload(4).invokestatic(bf, "precompiledLoad", MethodTypeDesc.of(clo, rd, ConstantDescs.CD_String, ConstantDescs.CD_String, tab, ClassDesc.of("se.krka.kahlua.vm.ChunkOrigin"))).areturn());
    }

    /** E11 (2/2): GameWindow.init starts the compile jobs right after loadModPackFiles. */
    static byte[] precompileStart(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.GW)) return pzbutter.Miss.because("LuaPrecompile.precompileStart: !m.thisClass().asInternalName().equals(Rewrites.GW)");
        ClassDesc bf = ClassDesc.of("pzbutter.LuaPrecompile");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("loadModPackFiles") && i.owner().asInternalName().equals("zombie/ZomboidFileSystem")) {
                    cb.invokestatic(bf, "precompileStart", MethodTypeDesc.of(ConstantDescs.CD_void)); seen[0]++;
                }
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("init") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }

    static final String GS = "zombie/network/GameServer";

    /** server-lua-precompiler: GameServer.doMinimumInit starts the compile jobs right after ZomboidFileSystem.loadMods(List). */
    static byte[] precompileStartServer(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(GS)) return pzbutter.Miss.because("LuaPrecompile.precompileStartServer: !m.thisClass().asInternalName().equals(GS)");
        ClassDesc bf = ClassDesc.of("pzbutter.LuaPrecompile");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("loadMods") && i.owner().asInternalName().equals("zombie/ZomboidFileSystem")) {
                    cb.invokestatic(bf, "precompileStartServer", MethodTypeDesc.of(ConstantDescs.CD_void)); seen[0]++;
                }
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("doMinimumInit") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }
}
