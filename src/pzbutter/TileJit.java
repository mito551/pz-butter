package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * tileJit: one compiler directive keeps the tier-1 compiler on IsoWorld.LoadTileDefinitions —
 * C1 bails out of it ("out of virtual registers") into a ~12s C2 OSR; with inlining into it
 * disabled C1 finishes in about 4s. Matches LoadTileDefinitions only, not the separate
 * LoadTileDefinitionsPropertyStrings. No @Patch, no Guard: non-fatal; the reply string is
 * checked and anything unexpected is logged, leaving the JIT as it is.
 */
public final class TileJit {
    static final String DIRECTIVE =
        "[ { match: \"zombie/iso/IsoWorld.LoadTileDefinitions\", c1: { inline: \"-*.*\" }, c2: { inline: \"-*.*\" } } ]";

    static volatile boolean tried;
    /** null not tried, true reply accepted, false reply unexpected. */
    static volatile Boolean ok;

    private TileJit() {}

    public static void init() {
        if (tried) return;
        tried = true;
        Thread t = new Thread(TileJit::install, "pzbutter-tileJit");
        t.setDaemon(true);
        t.start();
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
                ok = reply != null && reply.toString().startsWith("1 compiler directives added");
            } finally { Files.deleteIfExists(f); }
            if (!Boolean.TRUE.equals(ok)) Log.say("tileJit: directive not accepted: " + replyOf());
            else Log.say("tileJit: LoadTileDefinitions kept on C1");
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
