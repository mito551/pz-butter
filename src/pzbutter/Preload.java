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
        DevAudit.report("premain");
        try {
            Settings.load();
            ChadCoord.premain();
            LuajitCoord.premain();   // forces the yield keys before any rewrite arms
            LugliCoord.premain(); // writes Lugli's fastloading.* off values before any package application
            WovenJar.preInit();   // before any transformer or game class
            Training.preInit();   // before ZombieBuddy collects patches: a training run arms the dev scene hooks
            BootSampler.start(Thread.currentThread());
            try { ZbTransform.install(ZbAccess.instrumentation()); }
            catch (Throwable t) { try { Log.say("zbTransform install " + t); } catch (Throwable ignored) {} }
            ModWatch.preInit();   // the boot's mod-folder walk (getAllModFolders) runs before Main
            var inst = ZbAccess.instrumentation();
            var loaded = new HashSet<String>();
            if (inst != null) for (Class<?> c : inst.getAllLoadedClasses()) loaded.add(c.getName());   // before anything else loads
            if (Settings.flag("devCensus")) {
                try { Census.install(inst); }
                catch (Throwable t) {
                    try { Census.installFailure = String.valueOf(t); } catch (Throwable ignored) {}
                }
            }
            if (Settings.enabled && Settings.flag("wake")) {
                if (loaded.contains("zombie.iso.WorldStreamer")) {
                    try (var log = Preload.log()) {
                        log.begin(System.currentTimeMillis()).text("wake skipped WorldStreamer loaded before premain").end(System.currentTimeMillis());
                        log.flushBuf();
                    } catch (Throwable ignored) {}
                    StreamWake.transformState = false;
                    StreamWake.transformReason = "WorldStreamer loaded before premain";
                } else {
                    try {
                        inst.addTransformer(WovenJar.wrap(new WakeTransform(), "zombie/iso/WorldStreamer"::equals), false);
                        // transformState is set by WakeTransform when WorldStreamer actually loads/rewrites
                        try (var log = Preload.log()) {
                            log.begin(System.currentTimeMillis()).text("wake transform installed").end(System.currentTimeMillis());
                            log.flushBuf();
                        } catch (Throwable ignored) {}
                    } catch (Throwable t) {
                        StreamWake.transformState = false;
                        StreamWake.transformReason = String.valueOf(t);
                        try (var log = Preload.log()) {
                            log.begin(System.currentTimeMillis()).text("wakeTransform " + t).end(System.currentTimeMillis());
                            log.flushBuf();
                        } catch (Throwable ignored) {}
                    }
                }
            }
            ClassTransformer.diag("fileInflight branch: enabled=" + Settings.enabled + " bootPump=" + Settings.flag("bootPump") + " fileInflight=" + Settings.num("fileInflight") + " FileSystemImpl loaded=" + loaded.contains("zombie.fileSystem.FileSystemImpl"));
            if (Settings.enabled && (Settings.flag("bootPump") || FileKnobs.resolveInflight(Settings.num("fileInflight"), Runtime.getRuntime().availableProcessors()) > 0)) {
                if (loaded.contains("zombie.fileSystem.FileSystemImpl")) {
                    try (var log = Preload.log()) {
                        log.begin(System.currentTimeMillis()).text("fileInflight skipped FileSystemImpl loaded before premain").end(System.currentTimeMillis());
                        log.flushBuf();
                    } catch (Throwable ignored) {}
                    FileTransform.transformState = false;
                    FileTransform.transformReason = "FileSystemImpl loaded before premain";
                } else {
                    try {
                        // retransform-capable: the rewrite only changes two constants (no member added), so a class that got defined between the
                        // snapshot above and this call is retransformed below (C-195: the transformer was never offered FileSystemImpl)
                        inst.addTransformer(WovenJar.wrap(new FileTransform(), "zombie/fileSystem/FileSystemImpl"::equals), true);
                        FileTransform.transformState = false;   // set by the transform itself when it rewrites the class
                        for (Class<?> c : inst.getAllLoadedClasses()) {
                            if (!c.getName().equals("zombie.fileSystem.FileSystemImpl")) continue;
                            ClassTransformer.diag("fileInflight: FileSystemImpl was defined before the transformer, retransforming");
                            try { inst.retransformClasses(c); } catch (Throwable t) { ClassTransformer.diag("fileInflight retransform failed: " + t); }
                        }
                        FileTransform.transformReason = "FileSystemImpl not rewritten (loaded before the transformer?)";
                        try (var log = Preload.log()) {
                            log.begin(System.currentTimeMillis()).text("fileInflight transform installed").end(System.currentTimeMillis());
                            log.flushBuf();
                        } catch (Throwable ignored) {}
                    } catch (Throwable t) {
                        FileTransform.transformState = false;
                        FileTransform.transformReason = String.valueOf(t);
                        try (var log = Preload.log()) {
                            log.begin(System.currentTimeMillis()).text("fileInflight transform " + t).end(System.currentTimeMillis());
                            log.flushBuf();
                        } catch (Throwable ignored) {}
                    }
                }
            }
            if (Settings.enabled && (Settings.flag("texCompress") || Settings.flag("texCompressDiskCache"))) {   // the cache uses the same upload rewrite
                TexCompress.preInit();
                try {
                    TexTransform.transformState = false;   // set by the transform itself when it rewrites the class (at load, or on ZombieBuddy's retransform when TextureID loaded first)
                    TexTransform.transformReason = "TextureID not rewritten yet";
                    inst.addTransformer(WovenJar.wrap(new TexTransform(), "zombie/core/textures/TextureID"::equals), true);
                    try (var log = Preload.log()) {
                        log.begin(System.currentTimeMillis()).text("texCompress transform registered").end(System.currentTimeMillis());
                        log.flushBuf();
                    } catch (Throwable ignored) {}
                } catch (Throwable t) {
                    TexTransform.transformState = false;
                    TexTransform.transformReason = String.valueOf(t);
                    try (var log = Preload.log()) {
                        log.begin(System.currentTimeMillis()).text("texCompress transform " + t).end(System.currentTimeMillis());
                        log.flushBuf();
                    } catch (Throwable ignored) {}
                }
            }
            if (Settings.enabled && System.getProperty("pzbutter.harness") == null) ZbOrder.install();
            DefDiag.maybeStart(inst);
            HangDump.maybeStart();
            Runnable fast = fast(inst, loaded);   // registered before the worker transformer defines its classes
            var list = WorkerList.load(gameRevision());
            var d = decide(gameRevision(), list, Settings.num("frameThreads"), Settings.flag("luaWorkerGate"),
                    Settings.enabled, ManagementFactory.getRuntimeMXBean().getInputArguments(), inst != null, loaded);
            if (!d.install()) { reason = d.reason(); state = State.OFF; fast.run(); return; }
            install(inst, list);
            fast.run();
        } catch (Throwable t) {
            reason = "premain: " + t; state = State.OFF;
        } finally {
            running = false;
        }
    }

    private static Runnable fast(Instrumentation inst, Set<String> loaded) {
        if (!Settings.enabled) return () -> {};
        try {
            Runnable finish = FastTransform.install(inst, loaded);
            return () -> {
                try { finish.run(); }
                catch (Throwable t) { try { Log.say("fastTransform install " + t); } catch (Throwable ignored) {} }
            };
        } catch (Throwable t) {
            try { Log.say("fastTransform install " + t); } catch (Throwable ignored) {}
            return () -> {};
        }
    }

    /** Installs the transformer, defines every listed class, checks the markers. Any path ending OFF has removed the transformer. */
    static void install(Instrumentation inst, WorkerList list) {
        java.lang.instrument.ClassFileTransformer t = null;
        try {
            Scratch.init(list);
            var log = Preload.log();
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
                    reason = String.valueOf(miss); state = State.OFF;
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

    /** The loaded class declares the marker (only WorkerTransform adds it). getDeclaredField does not initialise the class. */
    static boolean hasMarker(String cls, ClassLoader loader) {
        try {
            Class.forName(cls, false, loader).getDeclaredField(WorkerTransform.MARKER);
            return true;
        } catch (Throwable e) {
            return false;
        }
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
