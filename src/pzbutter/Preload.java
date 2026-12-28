package pzbutter;

import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.attribute.ConstantValueAttribute;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.instrument.Instrumentation;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The ZB preload gate: whether the frame-worker class transformer is installed. Decision is pure; see decide. */
final class Preload {
    private Preload() {}

    static LogSink log() throws java.io.IOException { return new LogSink(Dirs.state("preload.log"), 1 << 20); }

    /** Appends one line to an open premain log without reopening/truncating it; ignores null or I/O errors. */
    static void note(LogSink log, String msg) {
        if (log == null) return;
        try {
            long now = System.currentTimeMillis();
            log.begin(now).text(msg).end(now);
            log.flushBuf();
        } catch (Throwable ignored) {}
    }

    enum State { ACTIVE, NEEDS_RESTART, OFF }

    record Decision(boolean install, String reason) {}

    static volatile State state = State.NEEDS_RESTART;
    static volatile String reason = "";
    static volatile boolean ran;
    /** True only while premain runs; Side must not resolve game fields before the worker transform is installed. */
    static volatile boolean running;

    /** The first failing check is the reason. jvmArgs and loadedClassNames are never null. */
    static Decision decide(String gameRevision, WorkerList list, int frameThreads, boolean luaWorkerGate, boolean enabled,
                           List<String> jvmArgs, boolean instrumentationPresent, Set<String> loadedClassNames) {
        if (!enabled) return no("enabled=false");
        if (frameThreads <= 1) return no("frameThreads=" + frameThreads);
        if (!luaWorkerGate) return no("luaWorkerGate=false");
        if (!instrumentationPresent) return no("no ZombieBuddy Instrumentation");
        if (list == null) return no("no list for revision " + gameRevision);
        if (!list.revision().equals(gameRevision)) return no("revision " + gameRevision + " != list " + list.revision());
        // An AOT/CDS cache is no reason on its own: a class it preloads is caught below, and install() checks every listed class's marker.
        for (String c : list.classes())
            if (loadedClassNames.contains(c)) return no(c + " loaded before the preload");
        return new Decision(true, "");
    }

    static boolean active() { return state == State.ACTIVE; }

    /** True when the current ZB mod set includes PZ Butter (mod id PZButter), or when it is unknown (null). */
    static boolean inModList(java.util.Set<String> currentModSet) {
        return currentModSet == null || currentModSet.contains("PZButter");
    }

    /** Status line text for Main.main. */
    static String status() {
        if (!ran) {
            try {
                if (!Settings.enabled) return "off (enabled=false)";
                int n = Settings.num("frameThreads");
                if (n <= 1) return "off (frameThreads=" + n + ")";
                if (!Settings.flag("luaWorkerGate")) return "off (luaWorkerGate=false)";
            } catch (Throwable ignored) {}
            return "needs a restart";
        }
        return switch (state) {
            case ACTIVE -> "active (" + classCount + " classes, " + scratchCount + " scratch fields)";
            case NEEDS_RESTART -> "needs a restart";
            case OFF -> "off (" + reason + ")";
        };
    }

    private static volatile int classCount, scratchCount;

    /** ZB PREMAIN entry (via PreMain). Never throws; a second call returns at once. */
    static synchronized void premain(String[] args) {
        if (ran) return;
        ran = true;
        running = true;
        ZbAccess.audit("premain");
        Log.holdEarly();   // C-296: replayed at ZombieBuddy's loadMods, the first point whose lines reach the game's log
        try (LogSink log = openLogQuietly()) {
            Settings.load();
            ModCoords.premainAll();   // Chad, pz-luajit (forces the yield keys before any rewrite arms), Lugli (writes its fastloading.* off values)
            ModCompat.premain();   // what stood down at last launch's Main, before any rewrite arms
            WovenJar.preInit();   // before any transformer or game class
            Training.preInit();   // before ZombieBuddy collects patches: a training run arms the dev scene hooks
            BootSampler.start(Thread.currentThread());
            PatchLoad.install(ZbAccess.instrumentation());   // zbPatchBatch: before any mod's patch class is defined
            try { ZbTransform.install(ZbAccess.instrumentation()); }
            catch (Throwable t) { try { Log.say("zbTransform install " + t); } catch (Throwable ignored) {} }
            ModPremain.install(FastTransform.Registrar.of(ZbAccess.instrumentation()));   // Atmospheric Light, GL pops, Real Water, mod ports: one transformer
            ModWatch.preInit();   // the boot's mod-folder walk (getAllModFolders) runs before Main
            var inst = ZbAccess.instrumentation();
            var loaded = new HashSet<String>();
            if (inst != null) for (Class<?> c : inst.getAllLoadedClasses()) loaded.add(c.getName());   // before anything else loads
            if (Settings.flag("devCensus")) {   // @dev-begin
                try { Census.install(inst); }
                catch (Throwable t) {
                    try { Census.installFailure = String.valueOf(t); } catch (Throwable ignored) {}
                }
            }   // @dev-end
            if (Settings.enabled && (Settings.flag("texCompress") || Settings.flag("texCompressDiskCache"))) {
                TexCompress.preInit();
            }
            if (Settings.enabled && System.getProperty("pzbutter.harness") == null) ZbOrder.install();
            DefDiag.maybeStart(inst);
            HangDump.maybeStart();
            Runnable fast = fast(inst, loaded, log);   // registered before the worker transformer defines its classes
            var list = WorkerList.load(gameRevision());
            int ft = FrameBatch.effectiveThreads(Settings.num("frameThreads"), Runtime.getRuntime().availableProcessors());
            if (list != null) Scratch.init(list);   // whatever is decided below: classes from the saved jar read their fields through it
            // A linked start cache loads the saved jar's classes before any agent. They hold this transform already; install() checks each marker.
            var d = decide(gameRevision(), list, ft, Settings.flag("luaWorkerGate"),
                    Settings.enabled, ManagementFactory.getRuntimeMXBean().getInputArguments(), inst != null, WovenJar.serving() ? Set.of() : loaded);
            if (!d.install()) { reason = d.reason(); state = State.OFF; note(log, "workers off: " + reason); fast.run(); return; }
            install(inst, list, log);
            fast.run();
        } catch (Throwable t) {
            reason = "premain: " + t; state = State.OFF;
        } finally {
            loadHosts(ClassLoader.getSystemClassLoader());   // after our transformers, before ZombieBuddy installs our hooks
            running = false;
        }
    }

    /**
     * Game classes ZombieBuddy itself hooks that surround a class we hook. Patching an already loaded inner class loads the one around it in
     * the middle of the patch step, and such a class gets no hooks. For ZomboidFileSystem that is ZombieBuddy's loadMods hook: no Java mod
     * but the preloaded ones ran, whenever a mod preloaded before us had loaded PZFolder. Loaded here, it is hooked like any other.
     */
    static final List<String> HOSTS = List.of("zombie.ZomboidFileSystem");

    static void loadHosts(ClassLoader loader) {
        for (String c : HOSTS) try { Class.forName(c, false, loader); } catch (Throwable ignored) { }
    }

    private static LogSink openLogQuietly() {
        try { return Preload.log(); } catch (Throwable ignored) { return null; }
    }

    private static Runnable fast(Instrumentation inst, Set<String> loaded, LogSink log) {
        if (!Settings.enabled) return () -> {};
        try {
            Runnable finish = FastTransform.install(inst, loaded);
            note(log, "fastTransform installed (inst=" + (inst != null) + ")");
            return () -> {
                try { finish.run(); }
                catch (Throwable t) { try { Log.say("fastTransform install " + t); } catch (Throwable ignored) {} }
            };
        } catch (Throwable t) {
            note(log, "fastTransform install failed: " + t);
            try { Log.say("fastTransform install " + t); } catch (Throwable ignored) {}
            return () -> {};
        }
    }

    /** Installs the transformer, defines every listed class, checks the markers. Any path ending OFF has removed the transformer. */
    static void install(Instrumentation inst, WorkerList list) {
        try (LogSink log = openLogQuietly()) { install(inst, list, log); }
        catch (Throwable ignored) {}
    }

    static void install(Instrumentation inst, WorkerList list, LogSink log) {
        java.lang.instrument.ClassFileTransformer t = null;
        try {
            Scratch.init(list);
            // C-328: a listed class that is already loaded cannot get its fields any more (a retransform may not change the schema); name them
            java.util.Set<String> want = new java.util.HashSet<>(list.classes());
            java.util.List<String> early = new java.util.ArrayList<>();
            for (Class<?> k : inst.getAllLoadedClasses()) if (want.contains(k.getName())) early.add(k.getName());
            if (!early.isEmpty() && !WovenJar.serving()) {
                java.util.Collections.sort(early);
                reason = "already loaded before the transformer: " + early.size() + " of " + want.size() + " (" + String.join(", ", early.subList(0, Math.min(5, early.size()))) + (early.size() > 5 ? ", ..." : "") + ")";
                state = State.OFF;
                return;
            }
            t = WovenJar.wrap(new WorkerTransform(list, log), name -> false);   // only bytes: the marker check below reads the loaded class
            var warm = resource(list.classes().get(0));   // warm-up: load the transformer's own classes first (a missing class fails at forName)
            if (warm != null) WorkerTransform.transform(warm, list);
            inst.addTransformer(t, false);
            var loader = ClassLoader.getSystemClassLoader();
            for (String c : list.classes()) Class.forName(c, false, loader);
            for (String c : list.classes()) {
                Throwable miss = null;
                try { Class.forName(c, false, loader).getDeclaredField(WorkerTransform.MARKER); }
                catch (Throwable e) { miss = e; }
                if (miss != null) {
                    try { inst.removeTransformer(t); } catch (Throwable ignored) {}
                    reason = c + ": " + miss; state = State.OFF;
                    return;
                }
            }
            classCount = list.classes().size();
            scratchCount = (int) list.scratch().stream().mapToInt(WorkerList.Scratch::k).distinct().count();
            state = State.ACTIVE;
        } catch (Throwable e) {
            try { if (t != null) inst.removeTransformer(t); } catch (Throwable ignored) {}
            reason = "premain: " + e; state = State.OFF;
        }
    }

    private static byte[] resource(String cls) throws java.io.IOException {
        try (var in = ClassLoader.getSystemResourceAsStream(cls.replace('.', '/') + ".class")) { return in == null ? null : in.readAllBytes(); }
    }

    private static Decision no(String why) { return new Decision(false, why); }

    /** The game's REVISION from zombie/GitVersion.class, read as bytes so the class is never loaded. "" on failure.
     *  A constant of the installed game, so parsed once and cached; a failed read is not cached. */
    private static volatile String revision;

    static String gameRevision() {
        String r = revision;
        if (r != null) return r;
        r = readRevision();
        if (!r.isEmpty()) revision = r;
        return r;
    }

    private static volatile String version;

    /**
     * The game's version as "major.minor" (42.22), from zombie/core/Core.class's static gameVersion = new GameVersion(major, minor, ...),
     * read as bytes so the class is never loaded. "" on failure (not cached). REVISION above is a git hash, not this.
     */
    /** The game versions Chad's and Lugli's part tables were checked against (C-320: 42.23 joins 42.22; the tables are about the mods, the version is their proxy). */
    static boolean coordVersion(String v) { return "42.22".equals(v) || "42.23".equals(v); }

    static String gameVersion() {
        String v = version;
        if (v != null) return v;
        v = readVersion();
        if (!v.isEmpty()) version = v;
        return v;
    }

    private static String readVersion() {
        try (var in = ClassLoader.getSystemResourceAsStream("zombie/core/Core.class")) {
            var cls = ClassFile.of().parse(in.readAllBytes());
            for (var m : cls.methods()) {
                if (!m.methodName().equalsString("<clinit>") || m.code().isEmpty()) continue;
                java.util.List<Integer> ints = new java.util.ArrayList<>();
                boolean inNew = false;
                for (var e : m.code().get()) {
                    if (e instanceof java.lang.classfile.instruction.NewObjectInstruction n) {
                        inNew = n.className().asInternalName().equals("zombie/core/GameVersion");
                        ints.clear();
                    } else if (inNew && e instanceof java.lang.classfile.instruction.ConstantInstruction c && c.constantValue() instanceof Integer i) {
                        ints.add(i);
                    } else if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.PUTSTATIC) {
                        if (inNew && f.name().equalsString("gameVersion") && ints.size() >= 2) return ints.get(0) + "." + ints.get(1);
                        inNew = false;
                    }
                }
            }
            return "";
        } catch (Throwable t) {
            return "";
        }
    }

    private static String readRevision() {
        try (var in = ClassLoader.getSystemResourceAsStream("zombie/GitVersion.class")) {
            var cls = ClassFile.of().parse(in.readAllBytes());
            for (var field : cls.fields()) {
                if (!field.fieldName().stringValue().equals("REVISION")) continue;
                var attr = field.findAttribute(Attributes.constantValue()).orElse(null);
                return attr == null ? "" : ((StringEntry) attr.constant()).stringValue();
            }
            return "";
        } catch (Throwable t) {
            return "";
        }
    }
}
