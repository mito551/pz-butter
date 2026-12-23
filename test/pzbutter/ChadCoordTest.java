package pzbutter;

import java.util.*;
import java.util.function.Predicate;

/** ChadCoord: the table and the wiring math, with injected predicates (no Chad jars here). */
final class ChadCoordTest {
    static void run() throws Exception {
        premainForcesBeforeRewrites();
        tableKeysAreKnown();
        chadOnNowForcesOursEvenWhenPzbWins();
        chadWinRowForcesOurs();
        pzbRowWritesChadOffFlag();
        ourPartOffWritesNoFlag();
        chadAbsentWritesNothing();
        keepRowDoesNothing();
        holderDroppedOnlyWhenEveryPartIsChadWon();
        unwatchedRowKeepsHolder();
        allOverride();
        partOverrideBeatsAll();
        jsonUndoWhenAbsent();
        noWholeFeatureForcedByUnionRows();
        inactiveEngineIsNotPresent();
        falseFlagKeyDoesNotThrow();
        System.out.println("[test] ChadCoordTest ok");
    }

    /** Arch Task 2: ourKeyOn used to call num() on a false FLAG key (NumberFormatException aborting JvmJson.init). */
    static void falseFlagKeyDoesNotThrow() {
        SelfTest.load("enabled=true\nrainSplashesFast=false\n");
        ChadCoord.jsonFlags(true, Settings::active, Map.of());   // every table key through the real predicate
        SelfTest.load("enabled=true\n");
    }

    /** C-318: Chad's agent on the command line but its engine refused to start: ChadCoord must not call Chad present. */
    static void inactiveEngineIsNotPresent() {
        assert ChadCoord.engineInactive(k -> k.equals("chad.advisor.inactive") ? "true" : null) : "the refused-start mark";
        assert !ChadCoord.engineInactive(k -> null) : "no mark: unchanged behaviour";
        assert !ChadCoord.engineInactive(k -> k.equals("chad.advisor.inactive") ? "false" : "x") : "explicitly active";
        String was = System.getProperty("chad.advisor.inactive");
        try {
            System.setProperty("chad.advisor.inactive", "true");
            assert !ChadCoord.present() : "inactive engine is not present";
        } finally {
            if (was == null) System.clearProperty("chad.advisor.inactive"); else System.setProperty("chad.advisor.inactive", was);
        }
    }

    static ChadCoord.Row row(String part) {
        ChadCoord.Row r = ChadCoord.row(part);
        if (r == null) throw new AssertionError("no row " + part);
        return r;
    }

    static final Map<String, ChadCoord.Side> NONE = Map.of();
    static final Predicate<ChadCoord.Row> ALL_ON = r -> true;

    static void tableKeysAreKnown() {
        Set<String> known = Keys.BY_NAME.keySet();
        for (ChadCoord.Row r : ChadCoord.TABLE) for (String k : r.ourKeys()) check(known.contains(k), "unknown key " + k + " in row " + r.part());
        check(ChadCoord.TABLE.size() == 50, "50 rows, got " + ChadCoord.TABLE.size());
    }

    /**
     * R-295: chadCoord forced animBonesParallel and playerLosFast off at main, after premain had rewritten AnimationPlayer and
     * IsoMovingObject with them on: every later retransform tried to change those classes' shape and failed (zbRetransformBatch
     * fell back one by one, 18.6 s; wovenJar's capture 44.5 s). The forced keys must be in place at premain.
     */
    static void premainForcesBeforeRewrites() {
        boolean en = Settings.enabled, was = Settings.forced("animBonesParallel");
        try {
            Settings.enabled = true;
            ChadCoord.presentForTest = true;
            Settings.unforce("animBonesParallel");
            ChadCoord.premain();
            check(Settings.forced("animBonesParallel"), "Chad's parts force ours at premain, before FastTransform rewrites");
        } finally {
            ChadCoord.presentForTest = null;
            Settings.enabled = en;
            if (!was) Settings.unforce("animBonesParallel");
        }
    }

    static void chadOnNowForcesOursEvenWhenPzbWins() {
        check(ChadCoord.mainForces(ALL_ON, NONE).contains("rainSplashesFast"), "rainfast is PZB's but Chad is still on this launch");
    }

    static void chadWinRowForcesOurs() {
        check(ChadCoord.mainForces(ALL_ON, NONE).contains("lightVisionOnce"), "lightmemo is Chad's");
    }

    static void pzbRowWritesChadOffFlag() {
        List<String> f = ChadCoord.jsonFlags(true, k -> true, NONE);
        check(f.contains("-Dchad.rainfast=off") && f.contains("-Dchad.joinfast2=off") && f.contains("-Dchad.lightstamp=off"), "PZB rows: " + f);
        check(!f.contains("-Dchad.lightmemo=off"), "CHAD row writes no flag");
    }

    static void ourPartOffWritesNoFlag() {
        check(!ChadCoord.jsonFlags(true, k -> !k.equals("rainSplashesFast"), NONE).contains("-Dchad.rainfast=off"), "our key off");
    }

    static void chadAbsentWritesNothing() {
        check(ChadCoord.jsonFlags(false, k -> true, NONE).isEmpty(), "absent");
        check(ChadCoord.mainForces(r -> false, NONE).isEmpty(), "Chad off nowhere forces nothing");
    }

    static void keepRowDoesNothing() {
        check(!ChadCoord.mainForces(ALL_ON, NONE).contains("telemetryLevel"), "ao is KEEP");
        check(row("ao").winner() == ChadCoord.Side.KEEP, "ao KEEP");
        // parts their build compiles off cost us nothing; the set-backed seen list is their playerlos
        check(row("impostor").ourKeys().isEmpty() && row("zmodelbudget").ourKeys().isEmpty(), "disabled parts force nothing off");
        check(row("playerlos").winner() == ChadCoord.Side.CHAD && row("playerlos").ourKeys().contains("playerLosFast"), "playerlos row");
    }

    static void holderDroppedOnlyWhenEveryPartIsChadWon() {
        Map<String, String[]> hp = Map.of("A.B", new String[] {"lightmemo", "lightstamp"}, "C.D", new String[] {"lightmemo"});
        check(ChadCoord.droppedHolders(ALL_ON, NONE, hp).equals(Set.of("C.D")), "lightmemo alone drops; with lightstamp, which is ours, it stays");
        check(ChadCoord.droppedHolders(ALL_ON, NONE, ChadCoord.HOLDER_PARTS).equals(Set.of("LightingPatches.VisionMemo", "LightingPatches.VisionOnce")),
            "the real table: " + ChadCoord.droppedHolders(ALL_ON, NONE, ChadCoord.HOLDER_PARTS));
        Map<String, String[]> w = Map.of("X.Y", new String[] {"hordebatch"}, "X.Z", new String[] {"hordebatch", "lightstamp"});
        Set<String> d = ChadCoord.droppedHolders(ALL_ON, NONE, w);
        check(d.equals(Set.of("X.Y")), "only the all-Chad holder drops: " + d);
    }

    static void unwatchedRowKeepsHolder() {
        check(ChadCoord.droppedHolders(ALL_ON, NONE, Map.of("A.B", new String[] {"joinfast3"})).isEmpty(), "joinfast3 unwatched");
    }

    static void allOverride() {
        Map<String, ChadCoord.Side> o = ChadCoord.overrides("all=pzb");
        check(ChadCoord.side(row("lightmemo"), o) == ChadCoord.Side.PZB, "all=pzb");
        check(ChadCoord.jsonFlags(true, k -> true, o).contains("-Dchad.lightmemo=off"), "all=pzb writes lightmemo off");
    }

    static void partOverrideBeatsAll() {
        Map<String, ChadCoord.Side> o = ChadCoord.overrides("all=pzb,lightmemo=chad");
        check(ChadCoord.side(row("lightmemo"), o) == ChadCoord.Side.CHAD && ChadCoord.side(row("rainfast"), o) == ChadCoord.Side.PZB, "part beats all");
    }

    static void jsonUndoWhenAbsent() {
        String json = "{\"vmArgs\":[\"-Xmx1g\",\"-Dpzbutter.chad=-Dchad.rainfast=off\",\"-Dchad.rainfast=off\"]}";
        String out = JvmJson.apply(json, List.of(new JvmJson.Edit("chad", List.of(), v -> false)));
        check(!out.contains("-Dchad.rainfast=off") && !out.contains("pzbutter.chad"), "undo removes exactly our items: " + out);
    }

    static void noWholeFeatureForcedByUnionRows() {
        Set<String> forced = ChadCoord.mainForces(ALL_ON, NONE);
        for (String k : List.of("luaBudget", "luaTickHz", "bakeScheduler", "scriptParserFast", "luaBudgetAuto"))
            check(!forced.contains(k), "must stay on when Chad is present: " + k);
    }

    static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
