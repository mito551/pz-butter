package pzbutter;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * chadCoord (Plan 42): with Chad Optimizer installed, each part both mods have runs on one side only.
 * Chad's agent starts before PZ Butter (F1), so our side can only reach it through the launcher JSON for the NEXT
 * launch ({@code -Dchad.<part>=off}, see {@link #jsonFlags}); this launch's own keys are forced at main. The table
 * is the Task 2 verdict ledger: PZB = our part stays and Chad's goes off, CHAD = Chad's stays and ours yields,
 * KEEP = both run. Rows still open carry their provisional side until a run (Task 5) settles them.
 */
final class ChadCoord {
    private ChadCoord() {}

    enum Side { PZB, CHAD, KEEP }

    /** part = Chad's switch key, prop = its -Dchad.&lt;prop&gt; id, offFile = the menu's off file in ~/Zomboid, watches = on Chad's stand-aside list (F4) */
    record Row(String part, String prop, String offFile, List<String> ourKeys, Side winner, String scene, boolean watches) {}

    // Guard (2026-12-10): a row forces ONLY the keys that are the real overlap. `pacing` and `zombiegate` were first generated from a method-level union that pulled in the Lua governors and the telemetry hooks (luaBudget, bakeScheduler, soundTickHz...), which would have switched off whole features; `chunkbake`, `microtrims` and `worldfast` are bundles with a provisional verdict below 0.65, so both run (KEEP) until a measured row says otherwise.
    static final List<Row> TABLE = List.of(
        new Row("animfast", "animfast", "chad-animfast.off", List.of("isLocalFast"), Side.KEEP, "S6", false),
        new Row("animlod", "animlod", "chad-animlod.off", List.of("zombieAnimDistantSkip", "zombieBoneSkipOffscreen"), Side.CHAD, "S6", false),
        new Row("animpar", "animpar", "chad-animpar.off", List.of("animBonesParallel", "animTransformPool", "zombieAnimDistantSkip", "zombieBoneSkipOffscreen"), Side.CHAD, "S6", false),
        new Row("animstep", "animstep", "chad-animstep.off", List.of("isLocalFast"), Side.KEEP, "S6", false),
        new Row("ao", "ao", "chad-ao.off", List.of("bakeBudgetFence", "bakeBudgetPriced", "bakeMipLevels"), Side.KEEP, "", false),
        new Row("bootfast", "bootfast", "chad-bootfast.off", List.of("bootDirCache", "luaInternConstants"), Side.CHAD, "B", false),
        new Row("bootscan", "bootscan", "chad-bootscan.off", List.of("bootDirCache", "luaFastGlobals", "luaListWalk", "modScanWalk", "uiLuaFast"), Side.CHAD, "B", false),
        new Row("chunkbake", "chunkbake", "chad-chunkbake.off", List.of("bakeScheduler", "translucentTilesInChunkTexture"), Side.KEEP, "S3", true),
        new Row("farlod", "farlod", "chad-farlod.off", List.of("zombieSimLodSteps", "zombieSimLodTiles"), Side.CHAD, "S6", false),
        new Row("fsr", "fsr", "chad-fsr.off", List.of("bakeBudgetFence", "bakeBudgetPriced", "bakeMipLevels"), Side.KEEP, "", false),
        new Row("gridspread", "gridspread", "chad-gridspread.off", List.of("chunkHandoffDivisor", "chunkHandoffFrameBudgetUs"), Side.CHAD, "S3", false),
        new Row("hordebatch", "hordebatch", "chad-hordebatch.off", List.of(), Side.CHAD, "", true),
        new Row("hottrim", "hottrim", "chad-hottrim.off", List.of("soundTickHz"), Side.CHAD, "S6", false),
        new Row("impostor", "impostor", "chad-impostor.off", List.of(), Side.KEEP, "S6", false),
        new Row("itemlookup", "itemlookup", "chad-itemlookup.off", List.of("findItemKept", "findItemOnce"), Side.CHAD, "B", false),
        new Row("joinfast2", "joinfast2", "chad-joinfast2.off", List.of("scriptParserFast"), Side.PZB, "", false),
        new Row("joinfast3", "joinfast3", "chad-joinfast3.off", List.of(), Side.CHAD, "", false),
        new Row("lightbudget", "lightbudget", "chad-lightbudget.off", List.of("lightVisionOnce"), Side.KEEP, "S3", true),
        new Row("lightmemo", "lightmemo", "chad-lightmemo.off", List.of("lightVisionOnce"), Side.CHAD, "", false),
        new Row("lightstamp", "lightstamp", "chad-lightstamp.off", List.of("lightInfoOncePerFrame"), Side.PZB, "", true),
        new Row("loadhitch", "loadhitch", "chad-loadhitch.off", List.of("meshBufferFree", "mipsOnLoader", "texCompress", "texCompressDiskCache"), Side.PZB, "B", false),
        new Row("logoskip", "logoskip", "chad-logoskip.off", List.of(), Side.CHAD, "B", false),
        new Row("luaevfast", "luaevfast", "chad-luaevfast.off", List.of("luaBudget", "luaBudgetAuto", "luaTickHz", "luaWorkerGate", "luaZombieLod", "squareDefer"), Side.KEEP, "S6", false),
        new Row("luajava", "luajava", "chad-luajava.off", List.of("luaGcNoop", "uiRetained", "uiTickStagger"), Side.KEEP, "S6", false),
        new Row("luaprof", "luaprof", "chad-luaprof.off", List.of("bakeScheduler", "frameStartGate", "gridStackInterval", "hitchSampler", "logDedupe", "luaBudget", "luaFileWriteThrottle", "luaTickHz", "luaWorkerGate", "luaZombieLod", "mapStreetCache", "mapStreetMemo", "presentPacing", "qualityGovernor", "reflexSleep", "roofHideDebounceFrames", "slackWork", "soundTickHz", "spikeContext", "spikeContextWindowMs", "spikeThresholdMs", "stallProbe", "textWidthCache", "uiRetained"), Side.KEEP, "", false),
        new Row("luawarm", "luawarm", "chad-luawarm.off", List.of("bootDirCache", "luaFastGlobals", "luaInternConstants", "uiLuaFast"), Side.CHAD, "B", false),
        new Row("microtrims", "microtrims", "chad-microtrims.off", List.of("emitterIdleSkip", "entityUpdateParallel", "indexedHotLoops", "isLocalFast", "propIdCache", "soundTickHz", "statsNoBox"), Side.KEEP, "S6", false),
        new Row("pacing", "pacing", "chad-pacing.off", List.of("frameStartGate", "limiterSleep", "lowerCpuMode", "presentPacing", "reflexSleep", "slackWork"), Side.CHAD, "S3", false),
        new Row("perfreport", "perfreport", "chad-perfreport.off", List.of(), Side.PZB, "", false),   // C-284: Chad's freeze-report ThreadDump safepoints add 261-4842 ms to freezes
        new Row("playerlos", "playerlos", "chad-playerlos.off", List.of("playerLosFast", "playerLosParallel"), Side.CHAD, "S6", false),
        new Row("rainfast", "rainfast", "chad-rainfast.off", List.of("rainSplashesFast"), Side.PZB, "", false),
        new Row("resetparse", "resetparse", "chad-resetparse.off", List.of(), Side.CHAD, "B", false),
        new Row("schedpar", "schedpar", "chad-schedpar.off", List.of("indexedHotLoops", "schedulerClassifyParallel", "zombieSimLodSteps", "zombieSimLodTiles"), Side.CHAD, "S6", false),
        new Row("separate", "separate", "chad-separate.off", List.of("entityUpdatePipeline", "separateParallel", "zombieStatsFold"), Side.CHAD, "S6", false),
        new Row("simsteps", "simsteps", "chad-simsteps.off", List.of("animBonesParallel", "entityUpdatePipeline", "schedulerClassifyParallel", "zombieSimLodSteps", "zombieSimLodTiles", "zombieStatsFold"), Side.KEEP, "S6", false),
        new Row("smallfixes", "smallfixes", "chad-smallfixes.off", List.of("bodyLocationOnce", "translatorPlainText"), Side.KEEP, "", false),
        new Row("snowfast", "snowfast", "chad-snowfast.off", List.of("luaBudget", "luaBudgetAuto", "luaTickHz", "luaZombieLod"), Side.KEEP, "S6", false),
        new Row("srvbook", "srvbook", "chad-srvbook.off", List.of("chunkHandoffDivisor", "chunkHandoffFrameBudgetUs", "hotsaveSlack", "hotsaveStaged"), Side.KEEP, "", false),
        new Row("texcache", "texcache", "chad-texcache.off", List.of("texCompress", "texCompressDiskCache", "texCompressSkipDecode"), Side.PZB, "B", false),
        new Row("uiretain", "uiretain", "chad-uiretain.off", List.of("uiRetained"), Side.CHAD, "S6", true),
        new Row("vbo", "vbo", "chad-vbo.off", List.of("vboBatchKb"), Side.KEEP, "S3", false),
        new Row("vehbones", "vehbones", "chad-vehbones.off", List.of("vehicleAnimIdleSkip"), Side.PZB, "S6", true),
        new Row("vehiclegate", "vehiclegate", "chad-vehiclegate.off", List.of("chunkHandoffDivisor", "chunkHandoffFrameBudgetUs", "handoffBorderBits"), Side.KEEP, "S3", false),
        new Row("weatherfast", "weatherfast", "chad-weatherfast.off", List.of("rainTiles", "rainTilesInstanced"), Side.CHAD, "S3", false),
        new Row("worldfast", "worldfast", "chad-worldfast.off", List.of("bakeScheduler", "chunkHandoffDivisor", "chunkHandoffFrameBudgetUs", "chunkZExtentsFast", "cutawayInvalidateChanged", "cutawayRadius", "cutawayVisitPrefilter", "gridStackInterval", "handoffBorderBits", "occlusionGrantedOnly", "occlusionSkipLightingOnly", "roofHideDebounceFrames", "roofHideSpatial", "streamTiming", "wake"), Side.KEEP, "S3", false),
        new Row("worldsound", "worldsound", "chad-worldsound.off", List.of("hearingHoist", "soundTickHz", "soundZoneCache", "worldSoundCleanupFast", "worldSoundFast"), Side.CHAD, "S6", false),
        new Row("zanim", "zanim", "chad-zanim.off", List.of("animBonesParallel", "entityUpdatePipeline", "zombieStatsFold"), Side.CHAD, "S6", false),
        new Row("zcullsort", "zcullsort", "chad-zcullsort.off", List.of("zombieCullSortFast"), Side.CHAD, "S6", false),
        new Row("zmodelbudget", "zmodelbudget", "chad-zmodelbudget.off", List.of(), Side.KEEP, "S6", false),
        new Row("zombiegate", "zgate", "chad-zgate.off", List.of("luaZombieLod"), Side.CHAD, "S6", false));

    /** Our holders (Outer.Inner) that serve only the Chad parts named: dropped when every one of those parts is Chad's and on (E5: they would make Chad stand aside). */
    static final Map<String, String[]> HOLDER_PARTS = Map.of(
        "LoadPatches.ParseTokens", new String[] {"joinfast3"},
        "LightingPatches.VisionMemo", new String[] {"lightmemo"},
        "LightingPatches.VisionOnce", new String[] {"lightmemo"});

    /** Why each KEEP part runs beside ours (docs/findings/2026-12-10-chad-verdicts.md). */
    static final Map<String, String> WHY = Map.ofEntries(
        Map.entry("animfast", "shares only isLocal with isLocalFast; theirs speeds the animation step"),
        Map.entry("animstep", "shares only isLocal with isLocalFast; theirs speeds the animation step"),
        Map.entry("ao", "a visual feature, off by default; ours are bake budgets"),
        Map.entry("chunkbake", "a bundle; sched overlaps bakeScheduler and translucent overlaps translucentTilesInChunkTexture; no measured pick"),
        Map.entry("fsr", "an upscaler, off by default; ours are bake mip levels and budgets"),
        Map.entry("lightbudget", "theirs postpones a chunk's light update, ours makes one update cheaper"),
        Map.entry("luaevfast", "theirs speeds event dispatch, ours choose which handlers run"),
        Map.entry("luajava", "different methods; only the LuaCaller frame is shared"),
        Map.entry("impostor", "compiled off in their build, so it does no work"),
        Map.entry("zmodelbudget", "compiled off in their build, so it does no work"),
        Map.entry("luaprof", "a profiler; we have no equivalent"),
        Map.entry("microtrims", "a bundle that overlaps isLocalFast, statsNoBox, emitterIdleSkip and propIdCache, all off by default on our side"),
        Map.entry("simsteps", "replaces farlod's step rule with a one-step rule, adds no work of its own"),
        Map.entry("smallfixes", "bug fixes; no speed work to double"),
        Map.entry("snowfast", "theirs replaces three Immersive Snow functions, ours decide how often handlers run"),
        Map.entry("srvbook", "a server part"),
        Map.entry("vbo", "their batch and vboBatchKb set the same buffer size (theirs 1024 KB, ours stock); no measured pick"),
        Map.entry("vehiclegate", "defers vehicle work; ours budget the chunk hand-off on the same method"),
        Map.entry("worldfast", "a bundle that overlaps ours in several items (hand-off, chunk levels, wake, and off-by-default cutaway keys); not traced to call sites, no measured pick"));

    static boolean coordOn() {
        return Settings.enabled && Settings.flag("chadCoord");
    }

    /** F2: ChadBoot is among the JVM arguments, and Chad is not told to stand down. */
    /** Test seam: null = read the JVM arguments. */
    static volatile Boolean presentForTest;

    static boolean present() {
        if (presentForTest != null) return presentForTest;
        try {
            if ("on".equalsIgnoreCase(System.getProperty("chad.agent.conflict"))) return false;
            if (engineInactive(System::getProperty)) return false;
            for (String a : ManagementFactory.getRuntimeMXBean().getInputArguments())
                if (a.startsWith("-javaagent:") && a.contains("chadboot/ChadBoot.jar")) return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * C-318: the -javaagent argument is there but Chad's engine did not start (native Linux, 2026-12-14: boot.properties pointed at a
     * Wine path, so the payload was "missing"). The agent then leaves chad.advisor.inactive=true and none of the properties a running engine
     * sets (chad.agents.owner, ...). Without a running engine nothing of ours may stand aside for it. Only the observed negative signal
     * counts: a Chad version that renames it behaves as before.
     */
    static boolean engineInactive(java.util.function.UnaryOperator<String> prop) {
        return "true".equalsIgnoreCase(prop.apply("chad.advisor.inactive"));
    }

    /** Chad's part runs this launch: Chad present, not switched off by property, no off file. */
    static boolean chadOnNow(Row r) {
        if (!present()) return false;
        if ("off".equalsIgnoreCase(System.getProperty("chad." + r.prop()))) return false;
        return !Files.exists(Dirs.zomboid().toPath().resolve(r.offFile()));
    }

    static Side side(Row r, Map<String, Side> override) {
        Side s = override.get(r.part());
        if (s == null) s = override.get("all");
        return s != null ? s : r.winner();
    }

    /** our keys forced off this launch: every non-KEEP row whose Chad part runs (never both on, whoever wins) */
    /** Whole features a single overlapping Chad part must not switch off this launch: joinfast2 is the same one-pass comment strip as scriptParserFast (a tie PZ Butter wins), so Chad's part goes off next launch and ours stays on (ChadCoordTest). */
    static final Set<String> NEVER_FORCED = Set.of("scriptParserFast");

    static Set<String> mainForces(Predicate<Row> chadOn, Map<String, Side> override) {
        Set<String> out = ModCoords.standDown(rows(override), c -> chadOn.test(row(c.part())));
        out.removeAll(NEVER_FORCED);
        return out;
    }

    /** -Dchad.&lt;prop&gt;=off for the next launch: rows our side wins with one of our keys on */
    static List<String> jsonFlags(boolean present, Predicate<String> ourKeyOn, Map<String, Side> override) {
        List<String> out = new ArrayList<>();
        if (!present) return out;
        for (ModCoords.Row c : ModCoords.switchOff(rows(override), ourKeyOn)) {
            String prop = row(c.part()).prop();
            if (!prop.isEmpty()) out.add("-Dchad." + prop + "=off");
        }
        return out;
    }

    /** The table as ModCoords rows, the sides overridden. */
    private static List<ModCoords.Row> rows(Map<String, Side> override) {
        List<ModCoords.Row> out = new ArrayList<>();
        for (Row r : TABLE) {
            ModCoords.Winner w = switch (side(r, override)) {
                case PZB -> ModCoords.Winner.OURS;
                case CHAD -> ModCoords.Winner.THEIRS;
                case KEEP -> ModCoords.Winner.BOTH;
            };
            out.add(new ModCoords.Row(r.part(), r.ourKeys(), w, WHY.getOrDefault(r.part(), "")));
        }
        return out;
    }

    /** holder h is dropped when every part of holderParts.get(h) belongs to a watched row that Chad wins and runs */
    static Set<String> droppedHolders(Predicate<Row> chadOn, Map<String, Side> override, Map<String, String[]> holderParts) {
        Set<String> out = new TreeSet<>();
        for (Map.Entry<String, String[]> e : holderParts.entrySet()) {
            boolean all = e.getValue().length > 0;
            for (String p : e.getValue()) {
                Row r = row(p);
                if (r == null || !r.watches() || side(r, override) != Side.CHAD || !chadOn.test(r)) { all = false; break; }
            }
            if (all) out.add(e.getKey());
        }
        return out;
    }

    static Row row(String part) {
        for (Row r : TABLE) if (r.part().equals(part)) return r;
        return null;
    }

    /** "all=chad" or "all=pzb", then part ids: "all=pzb,animlod=chad" */
    static Map<String, Side> overrides(String dev) {
        return ModCoords.parseSideOverrides(dev, v -> switch (v) {
            case "pzb" -> Side.PZB;
            case "chad" -> Side.CHAD;
            case "keep" -> Side.KEEP;
            default -> null;
        });
    }

    /** the launcher JSON edit: our -Dchad.*=off items for the next launch (empty = undo); a player's conflict=on adds nothing */
    static JvmJson.Edit edit() {
        List<String> add = coordOn() && Preload.coordVersion(Preload.gameVersion())
            ? jsonFlags(present(), Settings::active, overrides(Settings.raw("devChadSide"))) : List.of();
        return new JvmJson.Edit("chad", add, v -> v.startsWith("-Dchad.agent.conflict=on"));
    }

    /** drop holders at the scan: package-visible for ZbScan */
    static boolean holderDropped(String outerInner) {
        Set<String> d = dropped;
        return d != null && d.contains(outerInner);
    }

    private static volatile Set<String> dropped;

    /** premain: the patch scan runs before main, so the dropped holders are decided here */
    static void premain() {
        try {
            if (!coordOn() || !present() || !Preload.coordVersion(Preload.gameVersion())) return;
            Map<String, Side> override = overrides(Settings.raw("devChadSide"));
            Settings.force(mainForces(ChadCoord::chadOnNow, override));   // R-295: before FastTransform rewrites (a key forced later leaves the rewrite in, and every retransform fails)
            dropped = droppedHolders(ChadCoord::chadOnNow, override, HOLDER_PARTS);
        } catch (Throwable t) {
            Log.say("chadCoord premain failed: " + t);
        }
    }

    static void main() {
        try {
            if (!coordOn()) { Log.say("chadCoord: off"); return; }
            if (!present()) { Log.say("chadCoord: no Chad Optimizer"); return; }
            String rev = Preload.gameVersion();
            if (!Preload.coordVersion(rev)) { Log.say("chadCoord: game version " + rev + " is not 42.22 or 42.23, skipping"); return; }
            Map<String, Side> override = overrides(Settings.raw("devChadSide"));
            Set<String> off = mainForces(ChadCoord::chadOnNow, override);
            Settings.force(off);
            dropped = droppedHolders(ChadCoord::chadOnNow, override, HOLDER_PARTS);
            Log.say("chadCoord: Chad present; ours off: " + String.join(",", off) + "; next launch Chad off: "
                + String.join(",", jsonFlags(true, Settings::active, override)) + "; holders dropped: " + String.join(",", dropped));
        } catch (Throwable t) {
            Log.say("chadCoord main failed: " + t);
        }
    }
}
