package pzbutter;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * luajitCoord (Plan 43, C-257): pz-luajit (a -javaagent that swaps nine Kahlua VM classes for a LuaJIT bridge) has priority over
 * PZ Butter. Findings: docs/findings/2026-12-10-pz-luajit-integration.md.
 * H1: while pz-luajit is installed and wanted, the launcher JSON carries no AOT items of ours (any -XX:AOTCache argument makes it run stock).
 * H2: the woven jar never saves the nine shadowed classes and its fingerprint names pz-luajit (their final bytes fail its stock-bytes gate).
 * H3: while pz-luajit is ACTIVE, no @Patch holder or body rewrite of ours touches a shadowed class (they would edit pz-luajit's bodies).
 * Yield: while it is ACTIVE, the Lua engine keys whose work LuaJIT does (or that read Kahlua bytecode it no longer has) are forced off.
 * Active, never merely installed: with pz-luajit aborted by a gate or switched off, our engine (luaJit included) runs as the fallback.
 */
public final class LuajitCoord {
    private LuajitCoord() {}

    /** pz-luajit's shadow.idx: the stock classes it swaps at load (internal names). */
    static final Set<String> SHADOWED = Set.of(
        "se/krka/kahlua/vm/KahluaThread", "se/krka/kahlua/vm/KahluaThread$Entry", "se/krka/kahlua/vm/Coroutine",
        "se/krka/kahlua/vm/LuaCallFrame", "se/krka/kahlua/vm/LuaClosure", "se/krka/kahlua/vm/Prototype",
        "se/krka/kahlua/j2se/KahluaTableImpl", "se/krka/kahlua/j2se/J2SEPlatform", "se/krka/kahlua/luaj/compiler/LuaCompiler");

    /** The classes pz-luajit's agent edits as they load: a saved copy would hold its edit and call methods a later agent may not have. */
    static final Set<String> EDITED = Set.of(
        "se/krka/kahlua/integration/expose/LuaJavaInvoker", "se/krka/kahlua/integration/expose/MultiLuaJavaInvoker",
        "se/krka/kahlua/converter/KahluaConverterManager", "se/krka/kahlua/integration/LuaCaller",
        "zombie/Lua/Event", "zombie/ui/UIElement", "zombie/Lua/LuaBackendClass");

    /** Findings 3, YIELD: pz-luajit does the job in the VM / Tier-B (FastInvoker, native rawget/strings), or the key reads Kahlua bytecode. KEEP keys stay: luaBudget, luaWorkerGate, luaRequireIndex (a Java list) and uiLuaFast (a Lua wrapper), which work with either engine. */
    static final List<String> YIELD = List.of("luaJit", "luaPrecompile", "luaInternConstants", "luaSkipEmpty", "luaPatternFast",
        "luaPatternNoPool", "luaPatternSingle", "luaStringFast", "luaJavaFast", "luaJavaFastNumbers", "luaJavaFastStubs",
        "luaIndexCache", "kahluaTableAlloc", "luaPairsEmpty", "luaBreakpointSkip", "fastDebugLua", "luaFrameKeep", "hordeTab",
        "uiUpdateOnce", "luaCompactTables", "luaStringPool", "luaFastGlobals", "luaLoadPrefilter", "devLuaLoadCheck");

    /** modsFeatures=false reads luajitCoord as stock (it is filed under the mod patches), but staying off pz-luajit's classes is no patch. */
    static boolean coordOn() {
        return Settings.enabled && (Settings.flag("luajitCoord") || !Settings.flag("modsFeatures"));
    }

    /** pz-luajit's agent is on the JVM arguments (-javaagent: on Linux/macOS, -agentpath: on Windows/Proton), or its PreMain left its marker. */
    static boolean present() {
        if (System.getProperty("pzluajit.active") != null) return true;
        try {
            return hasAgentArg(ManagementFactory.getRuntimeMXBean().getInputArguments());
        } catch (Throwable ignored) {
        }
        return false;
    }

    static boolean hasAgentArg(List<String> jvmArgs) {
        if (jvmArgs == null) return false;
        for (String a : jvmArgs) {
            if (a != null && (a.startsWith("-javaagent:") || a.startsWith("-agentpath:"))
                    && a.toLowerCase(Locale.ROOT).contains("pz-luajit")) return true;
        }
        return false;
    }

    /** pz-luajit registered its swap this launch: its PreMain runs before ZombieBuddy's, so the marker is set before ours. */
    public static boolean active() {
        return "1".equals(System.getProperty("pzluajit.active"));
    }

    /** H2: the woven jar leaves the shadowed classes out. */
    static boolean guarded() {
        return coordOn() && present() && (active() || shadowMatches());
    }

    private static Boolean matches;   // C-327: one answer per launch

    /**
     * C-327: pz-luajit's gate would let its swap run only when the game's nine stock classes still hash as its shadow.idx says. A jar built for
     * another game build aborts at load (the game runs stock), so holding AOT and the woven classes back for it costs for nothing.
     * Unreadable jar or index: true (the old behaviour, hold back).
     */
    static boolean shadowMatches() {
        if (matches != null) return matches;
        boolean r = true;
        try {
            String jar = agentJar();
            if (jar != null) {
                try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(jar)) {
                    var e = z.getEntry("shadow.idx");
                    if (e != null) {
                        String bad = mismatch(parseIndex(new String(z.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8)), LuajitCoord::stockBytes);
                        if (bad != null) { Log.say("luajitCoord: pz-luajit's shadow.idx does not match this game (" + bad + "): it will run stock, so AOT and the woven classes are not held back"); r = false; }
                    }
                }
            }
        } catch (Throwable t) { /* keep true */ }
        return matches = r;
    }

    private static String agentJar() {
        try { return extractAgentJar(ManagementFactory.getRuntimeMXBean().getInputArguments()); }
        catch (Throwable t) { return null; }
    }

    /** Extracts the pz-luajit jar path from either -javaagent:<jar>[=<opts>] or Windows/Proton -agentpath:<dll>=<jar>. */
    static String extractAgentJar(List<String> jvmArgs) {
        if (jvmArgs == null) return null;
        for (String a : jvmArgs) {
            if (a == null || !a.toLowerCase(Locale.ROOT).contains("pz-luajit")) continue;
            if (a.startsWith("-javaagent:")) {
                String p = a.substring("-javaagent:".length());
                int eq = p.indexOf(".jar=");
                return eq >= 0 ? p.substring(0, eq + 4) : p;
            }
            if (a.startsWith("-agentpath:")) {
                int eq = a.indexOf('=');
                if (eq > 0 && eq + 1 < a.length()) {
                    String p = a.substring(eq + 1);
                    int opt = p.indexOf(".jar=");
                    return opt >= 0 ? p.substring(0, opt + 4) : p;
                }
            }
        }
        return null;
    }

    private static byte[] stockBytes(String internalName) {
        try (var in = ClassLoader.getSystemResourceAsStream(internalName + ".class")) { return in == null ? null : in.readAllBytes(); }
        catch (java.io.IOException e) { return null; }
    }

    static java.util.Map<String, String> parseIndex(String text) {
        var m = new java.util.LinkedHashMap<String, String>();
        for (String l : text.split("\r?\n")) {
            String[] f = l.trim().split("\\s+");
            if (f.length == 2) m.put(f[0], f[1]);
        }
        return m;
    }

    /** The first class whose stock bytes are missing or hash differently from the index; null when all match. */
    static String mismatch(java.util.Map<String, String> index, java.util.function.Function<String, byte[]> stock) throws Exception {
        for (var e : index.entrySet()) {
            byte[] b = stock.apply(e.getKey());
            if (b == null) return e.getKey();
            var md = java.security.MessageDigest.getInstance("SHA-256");
            if (!java.util.HexFormat.of().formatHex(md.digest(b)).equalsIgnoreCase(e.getValue())) return e.getKey();
        }
        return null;
    }

    static Path agentJarPath() {
        String p = agentJar();
        return p == null || p.isBlank() ? null : Path.of(p);
    }

    /** True when the installed pz-luajit agent supports classpath-baked shadow classes (AOT compatible). */
    static boolean bakedCapable() {
        return "1".equals(System.getProperty("pzluajit.bakedCapable"));
    }

    /** Reads the verified /shadow/*.class entries from the pz-luajit agent jar for baking into woven.jar. */
    static java.util.Map<String, byte[]> shadowBytes(Path agentJar) {
        if (agentJar == null || !Files.isRegularFile(agentJar)) return java.util.Map.of();
        var out = new java.util.LinkedHashMap<String, byte[]>();
        try (var z = new java.util.zip.ZipFile(agentJar.toFile())) {
            for (String n : SHADOWED) {
                var e = z.getEntry("shadow/" + n + ".class");
                if (e == null) return java.util.Map.of();
                try (var in = z.getInputStream(e)) { out.put(n, in.readAllBytes()); }
            }
            return out;
        } catch (Throwable t) {
            Log.say("luajitCoord: cannot read shadow classes from " + agentJar + ": " + t);
            return java.util.Map.of();
        }
    }

    /** H1: no AOT items of ours for the next launch. luajitMode=off switches pz-luajit off, so AOT may come back. */
    // ponytail: a player's own enabled=false in pz-luajit.properties still blocks AOT; read that file here if someone runs that way
    static boolean guardsAot() {
        return guarded() && !"off".equals(Settings.mode("luajitMode"));
    }

    /** H1 with baked-shadow support: allows AOT once wovenDir holds a valid jar with pz-luajit's 9 shadow classes baked in. */
    static boolean guardsAot(Path wovenDir) {
        if (!guardsAot()) return false;
        if (bakedCapable() && wovenDir != null) {
            Path wj = WovenManifest.usableJar(wovenDir);
            if (wj != null && WovenManifest.hasBakedLuajit(wj)) return false;
        }
        return true;
    }

    /** H3: a holder or rewrite on this class must not run (internal name, '$' for nested). */
    static boolean skips(String internalName) {
        return active() && SHADOWED.contains(internalName);   // no switch: our edits of its classes halt the game
    }

    /**
     * H3 + Priority 2 Tier-B coordination for ZombieBuddy @Patch holders collected by PatchEngine.collectPatches.
     * Scoped strictly to PZ Butter's own holders (never drops another mod's patches):
     * - skips every holder targeting a shadowed Kahlua class (H3);
     * - skips LuaPatches.FastCall when yielding to pz-luajit's FastInvoker so LuaJavaInvoker.call has zero extra advice.
     */
    static boolean skipsHolder(Class<?> holder) {
        if (!active() || holder == null) return false;
        String name = holder.getName();
        if (!name.startsWith("pzbutter.")) return false;
        var p = holder.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
        if (p == null) return false;
        if (SHADOWED.contains(p.className().replace('.', '/'))) return true;
        return yields() && name.equals("pzbutter.LuaPatches$FastCall");
    }

    /** Yield table applies: pz-luajit active, coordination on, no devLuajitSide=pzb test arm. */
    static boolean yields() {
        return active() && coordOn() && !"pzb".equalsIgnoreCase(String.valueOf(Settings.raw("devLuajitSide")).trim());
    }

    private static void forceYield() {
        Settings.force(ModCoords.standDown(List.of(new ModCoords.Row("yield", YIELD, ModCoords.Winner.THEIRS, "pz-luajit runs the Lua")), r -> yields()));
    }

    static void premain() {
        try {
            VpPatches.luajitTableYield = active() && coordOn();
            forceYield();
        } catch (Throwable t) {
            Log.say("luajitCoord premain failed: " + t);
        }
    }

    /** C-258: instrumentation that reads Kahlua frames and closures, which pz-luajit's shadow classes do not fill the same way. */
    static final List<String> INSTRUMENTS = List.of("luaTiming", "luaBoundary", "uiTiming", "devLuaOpCensus", "handlerCensus", "hitchSampler", "luaErrorThrottle");

    /** The log suffix naming the instruments that are on and may read partial or no Lua data while pz-luajit is active; empty otherwise. */
    static String blind() {
        if (!active()) return "";
        var on = new java.util.ArrayList<String>();
        for (String k : INSTRUMENTS) if (Settings.flag(k)) on.add(k);
        return on.isEmpty() ? "" : "; Lua readings that may be partial under pz-luajit (frames and closures are its own): " + String.join(",", on);
    }

    /** Main: Settings.load cleared the forced set, so force again; write or take back the kill switch; one log line. */
    static void main() {
        try {
            VpPatches.luajitTableYield = active() && coordOn();
            if (!present()) return;   // silent: most players have no pz-luajit
            if (!coordOn()) { Log.say("luajitCoord: off"); return; }
            forceYield();
            boolean off = "off".equals(Settings.mode("luajitMode"));
            // it reads the file in ~/Zomboid, unless the game has another folder with one of its own
            for (Path props : new java.util.LinkedHashSet<>(List.of(Dirs.home().toPath().resolve("pz-luajit.properties"), Dirs.zomboid().toPath().resolve("pz-luajit.properties")))) {
                boolean there = Files.isRegularFile(props);
                if (!there && !props.startsWith(Dirs.home().toPath())) continue;
                String was = there ? Files.readString(props, StandardCharsets.UTF_8) : "";
                String now = killSwitch(was, off);
                if (!now.equals(was)) Files.writeString(props, now, StandardCharsets.UTF_8);
            }
            Log.say("luajitCoord: pz-luajit " + (active() ? "active" : "installed, not active (" + System.getProperty("pzluajit.reason", "no marker") + ")")
                + "; ours off: " + (yields() ? String.join(",", YIELD) : "none")
                + "; shadowed holders and rewrites " + (active() ? "skipped" : "run") + "; AOT " + (guardsAot(Dirs.out("woven").toPath()) ? "held back" : "allowed")
                + (off ? "; luajitMode=off: pz-luajit off from the next launch" : "")
                + blind());
        } catch (Throwable t) {
            Log.say("luajitCoord main failed: " + t);
        }
    }

    static final String MARK = "# PZ Butter luajitMode=off: the next line switches pz-luajit off; set luajitMode to auto or on to remove both";

    /** pz-luajit.properties with our block removed, then added at the end when off (Properties: the last enabled= wins). */
    static String killSwitch(String text, boolean off) {
        List<String> out = new ArrayList<>();
        String[] lines = text.split("\r?\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].equals(MARK)) { i++; continue; }   // our mark and the enabled=false under it
            out.add(lines[i]);
        }
        while (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) out.remove(out.size() - 1);
        if (off) { out.add(MARK); out.add("enabled=false"); }
        return out.isEmpty() ? "" : String.join("\n", out) + "\n";
    }
}
