package pzbutter;

import java.io.File;
import java.util.Arrays;
import java.util.List;

/** Plan 38 Task 1: every key carries a group, a kind, its range, its stock value and the keys it needs, from one META table. */
final class KeysMetaTest {
    private KeysMetaTest() {}

    /** Arch Task 1: the per-Key policy facts, pinned so moving them into META changes nothing. */
    static void factsPinned() {
        assert Keys.KNOWN_UNSAFE.equals(java.util.Set.of("zbScanCache", "hordeBatch", "occlusionGrantedOnly")) : Keys.KNOWN_UNSAFE;
        assert Keys.REVISION_GATED.equals(java.util.Set.of("loaderCpuFixes", "scriptParserFast", "modWatchAsync", "texCompress", "luaSkipEmpty", "uiLuaFast",
            "worldSoundCleanupFast", "hearingHoist", "worldSoundFast", "cutawayInvalidateChanged", "cutawayVisitPrefilter", "cutawayRadius", "cutawayFast", "edgeTestFast")) : Keys.REVISION_GATED;
        var want = java.util.Map.ofEntries(
            java.util.Map.entry(1, List.of("reflexSleep")),
            java.util.Map.entry(2, List.of("zombieAnimDistantSkip", "zombieBoneSkipOffscreen")),
            java.util.Map.entry(3, List.of("cutawayFast")),
            java.util.Map.entry(4, List.of("luaRequireIndex")),
            java.util.Map.entry(5, List.of("vsyncAdaptive")),
            java.util.Map.entry(6, List.of("frameStartGate", "zbRetransformBatch", "bootDirCache", "squareDefer", "chunkHandoffDivisor",
                "chunkHandoffFrameBudgetUs", "bakeScheduler", "hotsaveIntervalSec", "centerFirstLoad", "frameThreads")),
            java.util.Map.entry(7, List.of("zbPatchBatch")),
            java.util.Map.entry(8, List.of("bakeScheduler")),
            java.util.Map.entry(9, List.of("bootDirCache")),
            java.util.Map.entry(10, List.of("inputLatch")),
            java.util.Map.entry(11, List.of("lootOddsFast")), java.util.Map.entry(12, List.of("jvmJson")),
            java.util.Map.entry(13, List.of("chunkHandoffDivisor", "hotsaveIntervalSec", "animFolderMissing")),
            java.util.Map.entry(14, List.of("vehicleSmooth")),
            java.util.Map.entry(15, List.of("centerFirstJoin", "horde", "vpServerExtraFrames")));
        assert Keys.DEFAULT_RESETS.keySet().equals(want.keySet()) : Keys.DEFAULT_RESETS;
        for (var e : want.entrySet()) assert java.util.Set.copyOf(Keys.DEFAULT_RESETS.get(e.getKey())).equals(java.util.Set.copyOf(e.getValue())) && Keys.DEFAULT_RESETS.get(e.getKey()).size() == e.getValue().size() : e.getKey();   // order within a revision is META order
        assert Keys.choices("presentPacing").equals(List.of("off", "on", "auto", "clock"));
        assert Keys.choices("modCompat").equals(List.of("off", "report", "auto"));
        assert Keys.choices("bootScreen").equals(List.of("butter", "lugli"));
        assert Keys.choices("gcMode").equals(List.of("stock", "g1", "auto"));
        assert Keys.choices("jitMode").equals(List.of("tiered", "c1play", "c2idle", "auto"));
        assert Keys.choices("vrr").equals(List.of("off", "on", "auto"));
        assert Keys.BY_NAME.get("defaultsRev").dflt().equals("15");
        assert Keys.BY_NAME.get("defaultsRev").dflt().equals(Integer.toString(java.util.Collections.max(Keys.DEFAULT_RESETS.keySet()))) : "defaultsRev is the highest reset revision";
        for (Keys.Key k : Keys.BY_NAME.values())
            if (k.type() == Keys.Type.MODE) assert Keys.choices(k.name()).contains(k.dflt()) : k.name();
        // Review Focus 2/3: the zbScanCache row has a tab and a comment with tokens in it; none of them counts
        var z = Keys.BY_NAME.get("zbScanCache");
        assert z.needs().isEmpty() && z.role() == Keys.Role.PART && !z.revisionGated() && !Keys.DEFAULT_RESETS.containsKey(99) : z;
        for (Keys.Key k : Keys.BY_NAME.values()) assert k.knownUnsafe() == java.util.Set.of("zbScanCache", "hordeBatch", "occlusionGrantedOnly").contains(k.name()) : k.name();
        assert Keys.BY_NAME.get("uiLuaFast").revisionGated() && Keys.BY_NAME.get("cutawayRadius").revisionGated() && Keys.RANGE.containsKey("cutawayRadius");
        // Review Focus 1: defaultsRev=6 loses the rev 7 and 8 keys once, keeps frameStartGate (rev 6)
        var p = new java.util.Properties();
        p.setProperty("defaultsRev", "6"); p.setProperty("zbPatchBatch", "false"); p.setProperty("bakeScheduler", "true"); p.setProperty("frameStartGate", "false"); p.setProperty("jvmJson", "false");
        Settings.applyDefaultResets(p);
        assert p.getProperty("zbPatchBatch") == null && p.getProperty("bakeScheduler") == null : p;
        assert "false".equals(p.getProperty("frameStartGate")) && "15".equals(p.getProperty("defaultsRev")) && p.getProperty("jvmJson") == null : p;
    }

    /** Arch Task 2 (Review Focus 4, 5): mode() follows Keys.choices and a gated key answers its stock value; active() never throws on a false FLAG. */
    static void modeAndActive() {
        SelfTest.load("enabled=true\npresentPacing=bogus\ngcMode=bogus\nmodCompat=report\nbootScreen=off\n");
        assert Settings.mode("presentPacing").equals("auto") : Settings.mode("presentPacing");
        assert Settings.mode("gcMode").equals("auto") ? Keys.BY_NAME.get("gcMode").dflt().equals("auto") : Settings.mode("gcMode").equals(Keys.BY_NAME.get("gcMode").dflt()) : Settings.mode("gcMode");
        assert Settings.mode("modCompat").equals("report");
        assert Settings.mode("bootScreen").equals("off");
        SelfTest.load("enabled=true\npresentPacing=clock\n");
        assert Settings.mode("presentPacing").equals("clock");
        SelfTest.load("enabled=false\nmodCompat=auto\n");
        assert Settings.mode("modCompat").equals("off") : Settings.mode("modCompat");
        SelfTest.load("enabled=true\nlightingSyncPark=true\ngpuMaxFrames=2\ndriveTreeCutaway=false\n");
        assert Settings.active("lightingSyncPark") && Settings.active("gpuMaxFrames") && Settings.active("driveTreeCutaway");
        SelfTest.load("enabled=true\nlightingSyncPark=false\ngpuMaxFrames=0\ndriveTreeCutaway=true\n");
        assert !Settings.active("lightingSyncPark") && !Settings.active("gpuMaxFrames") && !Settings.active("driveTreeCutaway");
        SelfTest.load("enabled=false\ngpuMaxFrames=2\n");
        assert !Settings.active("gpuMaxFrames");
        SelfTest.load("enabled=true\n");
    }

    static void run() throws Exception {
        factsPinned();
        ownLineDecides();
        modeAndActive();
        for (Keys.Key k : Keys.BY_NAME.values()) {
            assert k.group() != null && k.kind() != null : k.name();
            assert (k.kind() == Keys.Kind.DEV) == k.name().startsWith("dev") : k.name();
            assert (k.kind() == Keys.Kind.DEV) == (k.group() == Keys.Group.DEV) : k.name();
            assert (k.kind() == Keys.Kind.DIAG) == (k.group() == Keys.Group.DIAG) : k.name();
            for (String n : k.needs()) assert Keys.BY_NAME.containsKey(n) : k.name() + " needs " + n;
            // C-222: a param is a constant (Settings.text / num / mode ignore the file for it): a settable TRADEOFF must be an option
            if (k.kind() == Keys.Kind.TRADEOFF && k.role() == Keys.Role.PARAM)
                assert !k.needs().isEmpty() && k.type() != Keys.Type.MODE && k.type() != Keys.Type.TEXT : k.name() + " is a TRADEOFF param that nothing can set";
        }
        assert Keys.BY_NAME.get("enabled").kind() == Keys.Kind.TOP;
        assert Keys.BY_NAME.get("treesInChunkTexture").kind() == Keys.Kind.TRADEOFF;
        assert Keys.BY_NAME.get("cutawayFast").kind() == Keys.Kind.SPEEDUP;
        assert Keys.BY_NAME.get("bakeFrameBudget").needs().equals(List.of("bakeScheduler"));
        assert Keys.BY_NAME.get("gpuMaxFrames").stockValue().equals("0");
        assert Keys.BY_NAME.get("driveTreeCutaway").stockValue().equals("true");
        // every old range survives exactly
        for (String line : ArchTest.golden("ranges-before-38.txt").split("\n")) {
            if (line.isBlank()) continue;
            String[] p = line.split(" ");
            assert Arrays.equals(Keys.RANGE.get(p[0]), new int[] { Integer.parseInt(p[1]), Integer.parseInt(p[2]) }) : p[0];
        }
        assert Keys.RANGE.size() == ArchTest.golden("ranges-before-38.txt").split("\n").length : "range count";
        // Plan 38 T7: only visible keys get a line in the template, and the overrides line is there
        String t = Keys.template();
        for (Keys.Key k : Keys.BY_NAME.values())
            assert t.contains("\n" + k.name() + "=") == Keys.visible(k) : k.name();
        assert SelfTest.dflt("overrides=");
        // every setting on the options page has a human name in Options.lua's TEXT table
        String lua = java.nio.file.Files.readString(java.nio.file.Path.of("mod/PZButter/42/media/lua/client/PZButter/Options.lua"));
        int onPage = 0;
        for (String row : Keys.pageRows().split("\n")) {
            String[] f = row.split("\t");
            if (f[0].equals("title")) continue;
            onPage++;
            assert lua.contains("\n\t" + f[1] + " = { \"") : "no page name for " + f[1];
        }
        // the 100-row cap was removed by the user 2026-12-09 (C-222 made about 22 tuning keys visible); to be gone over again once the needed configuration is clearer
        assert onPage > 0;
        // user rule 2026-12-07: under 50 option switches that do not depend on another key (an option with needs= is a sub-line of its parent; unit and group switches are not options)
        long free = Keys.BY_NAME.values().stream().filter(k -> Keys.visible(k) && k.role() == Keys.Role.OPTION && k.needs().isEmpty()).count();
        assert free > 0;   // the 50-switch cap was removed with the row cap (user 2026-12-09); see above
        // user rule 2026-12-22: the page shows modes, unsafe switches and trade-offs; no number, sub-switch, merged follower, master, group, unit or safe-win switch
        // bootScreen is the one conditional row: shown only while Lugli Fast Loading is installed (hermetic pin: none)
        LugliCoord.installedMemo = java.util.Set.of();
        java.util.Set<String> page = new java.util.HashSet<>();
        for (String row : Keys.pageRows().split("\n")) { String[] f = row.split("\t"); if (!f[0].equals("title")) page.add(f[1]); }
        // user rule 2026-12-26: every dropdown above the first tick box, except those of frame delivery
        String rows = Keys.pageRows(), above = rows.substring(0, rows.indexOf("flag\t"));
        assert above.startsWith("title\tTOP\tGeneral\nmode\t") : above;
        for (String row : rows.split("\n")) if (row.startsWith("mode\t")) assert above.contains(row) != row.endsWith("\tFRAME") : row;
        java.util.Set<String> safe = Keys.offPage();
        Keys.MERGED.forEach((parent, followers) -> followers.forEach(f -> {
            assert Keys.BY_NAME.get(f).dflt().equals(Keys.BY_NAME.get(parent).dflt()) : f + " default differs from " + parent;
            safe.add(f);
        }));
        for (Keys.Key k : Keys.BY_NAME.values()) {
            boolean want = (k.name().equals("horde")   // horde: the one mod-options switch of the crowd engine (Ruling T2)
                || Keys.visible(k) && k.kind() == Keys.Kind.TRADEOFF && k.type() != Keys.Type.TEXT && k.type() != Keys.Type.NUM && k.needs().isEmpty() && !safe.contains(k.name())
                || java.util.List.of("aotCache", "aotUnsigned", "zbsKeyCacheHours", "physicsStepHz", "driveStrength").contains(k.name()))   // user, 2026-12-26: the start-up extras are on the page; physicsStepHz & driveStrength added 2026-12-31
                && !(k.name().equals("bootScreen") && !LugliCoord.flInstalled()) && !(k.name().equals("luajitMode") && !LuajitCoord.present())
                && !(k.name().startsWith("horde") && !k.name().equals("horde"));   // horde sub-keys: properties only (Ruling T2)
            assert page.contains(k.name()) == want : k.name() + (want ? " missing from" : " should not be on") + " the page";
        }
    }

    /** What the player writes decides these: as parts of their unit the first two were on with jvmJson whatever the file said, and the hours stayed 0. */
    static void ownLineDecides() {
        File f = SelfTest.writeRaw("enabled=true\njvmJson=true\naotCache=true\n");
        Settings.load(f);
        assert !Settings.flag("jitSteady") && !Settings.flag("aotUnsigned") && ZbsKeys.hours() == 0 : "off until the player asks";
        assert Settings.setFromUi("aotUnsigned", "true").equals("true") && Settings.setValueFromUi("zbsKeyCacheHours", "6").equals("6");
        assert Settings.uiChoices("zbsKeyCacheHours").equals("0,1,2,3,4,5,6") && Settings.uiValue("zbsKeyCacheHours").equals("6");
        assert Settings.uiChoices("physicsStepHz").equals("0,60,100,120,144,200,240,300,400");
        assert Settings.uiChoices("driveStrength").equals("1,2,3");
        assert Settings.setValueFromUi("physicsStepHz", "120").equals("120") && Settings.uiValue("physicsStepHz").equals("120");
        Settings.load(f);
        assert Settings.num("physicsStepHz") == 120 : "physicsStepHz written from the page is read at the next start";
        Settings.setValueFromUi("physicsStepHz", "0");
        Settings.load(f);
        assert Settings.flag("aotUnsigned") && ZbsKeys.hours() == 6 && !Settings.flag("jitSteady") : "the page's writes are read at the next start";
        Settings.load(SelfTest.writeRaw("enabled=true\njvmJson=true\noverrides=+jitSteady +aotUnsigned zbsKeyCacheHours=2\n"));
        assert Settings.flag("jitSteady") && Settings.flag("aotUnsigned") && ZbsKeys.hours() == 2 : "the overrides line counts, too";
        // user, 2026-12-26: a feature without a measured gain is off; as parts of their unit the first two ran all the same
        f = SelfTest.writeRaw("enabled=true\ndefaultsRev=12\nanimFolderMissing=true\nchunkHandoffDivisor=5\nhotsaveIntervalSec=45\n");
        Settings.load(f);
        for (String k : List.of("modReadAhead", "smartTextureRelease", "animFolderMissing")) assert !Settings.flag(k) : k + " runs";
        assert Settings.num("chunkHandoffDivisor") == 0 && Settings.num("hotsaveIntervalSec") == 0 : "the game's own values";
        Settings.setFromUi("animFolderMissing", "true");
        Settings.load(f);
        assert Settings.flag("animFolderMissing") : "turned on by the player after the reset, it stays on";
        Settings.load(SelfTest.writeRaw("enabled=true\noverrides=+modReadAhead +smartTextureRelease\n"));
        assert Settings.flag("modReadAhead") && Settings.flag("smartTextureRelease") : "still there for who asks";
        SelfTest.load("");
    }
}
