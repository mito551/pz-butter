package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * tileJit: one compiler directive keeps the tier-1 compiler on IsoWorld.LoadTileDefinitions —
 * C1 bails out of it ("out of virtual registers") into a ~12s C2 OSR; with inlining into it
 * disabled C1 finishes in about 4s. Matches LoadTileDefinitions only, not the separate
 * LoadTileDefinitionsPropertyStrings. No @Patch, no Guard: non-fatal; the reply string is
 * checked and anything unexpected is logged, leaving the JIT as it is.
 *
 * The second directive keeps the big compiler (C2) off methods that take it seconds and hardly run: in four recordings of 2026-12-26 these cost about
 * 50 s of compiler time per session (HairRig.build 13 s, ByteBuddy's toFrame 15 s) for less than 0.1 s of their own running time each, in the same minutes
 * the game needs those threads. C1 code stays. A method that is not there matches nothing.
 */
public final class TileJit {
    static final String DIRECTIVE =
        "[ { match: \"zombie/iso/IsoWorld.LoadTileDefinitions\", c1: { inline: \"-*.*\" }, c2: { inline: \"-*.*\" } },\n"
        + "  { match: [ " + String.join(", ", java.util.stream.Stream.of(
            "hairphys/HairRig.build", "ceilinglights/Lamps.square", "xeg/camera/XEGSceneAsset.<init>",
            "me/zed_0xff/zombie_buddy/PatchEngine.applyPatches", "net/bytebuddy/asm/Advice$StackMapFrameHandler$Default$Initialization$2.toFrame",
            "io/github/classgraph/Classfile.readMethods", "io/github/classgraph/Classfile.extendScanningUpwards",
            "com/sun/org/apache/xerces/internal/impl/dtd/XMLDTDValidator.reset").map(m -> '"' + m + '"').toList())
        + " ], c2: { Exclude: true } } ]";

    static volatile boolean tried;
    /** null not tried, true reply accepted, false reply unexpected. */
    static volatile Boolean ok;

    private TileJit() {}

    public static void init() {
        if (tried) return;
        tried = true;
        Threads.daemon(TileJit::install, "pzbutter-tileJit").start();
    }

    static void install() {
        try {
            Path f = Files.createTempFile("pzbutter-tilejit", ".json");
            try {
                Files.writeString(f, DIRECTIVE);
                javax.management.MBeanServer s = java.lang.management.ManagementFactory.getPlatformMBeanServer();
                Object reply = s.invoke(new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"),
                    "compilerDirectivesAdd",
                    new Object[] {new String[] {f.toString()}}, new String[] {String[].class.getName()});
                ok = reply != null && reply.toString().startsWith("2 compiler directives added");
            } finally { Files.deleteIfExists(f); }
            if (!Boolean.TRUE.equals(ok)) Log.say("tileJit: directive not accepted: " + replyOf());
            else Log.say("tileJit: LoadTileDefinitions and eight rarely run methods kept on C1");
        } catch (Throwable t) {
            ok = false;
            Log.say("tileJit inert, JIT untouched: " + t);
        }
    }

    private static String replyOf() {
        Boolean o = ok;
        return o == null ? "no reply" : Boolean.TRUE.equals(o) ? "ok" : "unexpected reply";
    }

    static void resetForTest() { tried = false; ok = null; }
}
