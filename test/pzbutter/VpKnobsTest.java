package pzbutter;

import java.io.File;

/** VPMC 2/3 (knob scaling, the player's values kept) and 5 (the Windows commit reaction), on fake settings. */
final class VpKnobsTest {
    static final class Fake implements VpKnobs.Num {
        float v; final float min, max, step;
        Fake(float v, float min, float max, float step) { this.min = min; this.max = max; this.step = step; set(v); }   // like Viewpoint, a value is always on a step
        public float get() { return v; }
        public void set(float x) { v = Math.max(min, Math.min(max, Math.round(x / step) * step)); }
        public float min() { return min; }
        public float max() { return max; }
    }

    static File journal() throws Exception { File f = File.createTempFile("pzb-vpknobs", ".properties"); f.delete(); return f; }

    static VpKnobs.Spec spec(String field) {
        for (VpKnobs.Spec s : VpKnobs.SPECS) if ((s.cls() + "." + s.field()).endsWith(field)) return s;
        throw new AssertionError(field);
    }

    static void run() throws Exception {
        Addons.VP.resetForTest();
        assert VpKnobs.SPECS.length == 12 : "the far detail row is three settings, plus BUILD_MIN for the throttle: " + VpKnobs.SPECS.length;
        scalingFormula();
        tiersAndExactRestore();
        playerEdits();
        crashJournal();
        saveSeesThePlayersValues();
        commitReaction();
        trimGivesBackTheLimitItFound();
        throttleLevers();
        System.out.println("VpKnobsTest ok");
    }

    /** target = lo + (baseline - lo) * factor with lo = min(setting.min, baseline); the factor is floored per knob. */
    static void scalingFormula() {
        assert VpKnobs.target(100, 20, 200, 0.5f, false) == 60;
        assert VpKnobs.target(100, 20, 200, 1f, false) == 100 : "a factor of 1 is exactly the baseline";
        assert VpKnobs.target(100, 20, 200, 0.9995f, false) == 100;
        assert VpKnobs.target(10, 20, 200, 0.5f, false) == 20 : "a baseline under the minimum is clamped";
        assert VpKnobs.target(40, 0, 100, 0.1f, true) == 8 : "the nearest eight corpses stay 3D";
        assert VpKnobs.target(5, 0, 100, 0.5f, true) == 5 : "but never above the player's own value";
        assert VpKnobs.factor(spec("FloorBakes.BUDGET"), 5) == 0.70f : "floor over the tier's detail 0.55";
        assert VpKnobs.factor(spec("Corpses.MOST"), 5) == 0.55f;
        assert VpKnobs.factor(spec("FarWorld.DETAIL_1"), 3) == 0.94f;
        assert VpKnobs.factor(spec("ChunkBuilds.BUILD_MAX"), 1) == 0.85f;
    }

    static void tiersAndExactRestore() throws Exception {
        VpKnobs k = new VpKnobs(journal());
        Fake build = new Fake(7.3f, 1, 20, 0.1f), corpses = new Fake(40, 0, 100, 1);
        k.bind(spec("ChunkBuilds.BUILD_MAX"), build);
        k.bind(spec("Corpses.MOST"), corpses);
        float stock = build.v;
        for (int t : new int[] {1, 2, 3, 4, 5, 4, 3, 2, 1, 0}) k.tier(t);
        assert build.v == stock && corpses.v == 40 : build.v + " " + corpses.v;
        k.tier(5);
        assert corpses.v == 22 && build.v < stock : corpses.v;
    }

    /** At rest any change is the player's; while reduced only a higher value is, and the baseline never shrinks. */
    static void playerEdits() throws Exception {
        VpKnobs k = new VpKnobs(journal());
        Fake c = new Fake(40, 0, 100, 1);
        k.bind(spec("Corpses.MOST"), c);
        c.v = 30;           // edited at rest
        k.tier(5); k.tier(0);
        assert c.v == 30 : c.v;
        k.tier(5);
        c.v = 60;           // raised while reduced
        k.tier(0);
        assert c.v == 60 : "a higher edit is adopted: " + c.v;
        k.tier(5);
        c.v = 1;            // lowered while reduced: ignored
        k.tier(0);
        assert c.v == 60 : c.v;
    }

    static void crashJournal() throws Exception {
        File f = journal();
        VpKnobs first = new VpKnobs(f);
        Fake c = new Fake(40, 0, 100, 1);
        first.bind(spec("Corpses.MOST"), c);
        first.tier(5);                       // reduced, then the process dies
        Fake again = new Fake(c.v, 0, 100, 1);
        VpKnobs second = new VpKnobs(f);
        second.bind(spec("Corpses.MOST"), again);
        assert again.v == 40 : "a dirty journal restores the player's value on bind: " + again.v;
        again.v = 25;                        // after a clean state the journal must not override the player
        second.tier(1); second.tier(0);
        Fake third = new Fake(25, 0, 100, 1);
        new VpKnobs(f).bind(spec("Corpses.MOST"), third);
        assert third.v == 25 : third.v;
    }

    /** Viewpoint's save writes every setting's current value: it must see the player's values. */
    static void saveSeesThePlayersValues() throws Exception {
        VpKnobs k = new VpKnobs(journal());
        Fake c = new Fake(40, 0, 100, 1);
        k.bind(spec("Corpses.MOST"), c);
        k.tier(5);
        float reduced = c.v;
        k.beforeSave();
        assert c.v == 40 : c.v;
        k.afterSave();
        assert c.v == reduced : c.v;
        k.restore();
        assert c.v == 40;
    }

    /** Commit left under 1536 MiB: cooker knobs to their minimum and the pools trimmed; back at 2560 MiB. */
    static void commitReaction() throws Exception {
        VpKnobs k = new VpKnobs(journal());
        Fake cooking = new Fake(6, 1, 12, 1), corpses = new Fake(40, 0, 100, 1);
        k.bind(spec("ChunkBuilds.MAX_COOKING"), cooking);
        k.bind(spec("Corpses.MOST"), corpses);
        long[] used = {400L << 20};
        long[] limit = {1024L << 20};
        Fake chosen = new Fake(1024, 128, 4096, 64);
        VpKnobs.Trim pool = new VpKnobs.Trim(chosen, () -> used[0], v -> limit[0] = v, () -> limit[0]);
        k.pools(pool);
        k.commit(2000);
        assert cooking.v == 6 && chosen.v == 1024 : "above the trigger: nothing";
        k.commit(1500);
        assert cooking.v == 1 && corpses.v == 40 : "only cooker knobs drop";
        assert chosen.v == 512 && limit[0] == 512L << 20 : "used x 1.25 + 16 = 516, on the setting's 64 step: " + chosen.v;
        k.commit(2000);
        assert cooking.v == 1 : "hysteresis";
        k.tier(0);
        assert cooking.v == 1 : "a tier change keeps the emergency";
        k.commit(2600);
        assert cooking.v == 6 && chosen.v == 1024 && limit[0] == 1024L << 20;
        k.commit(1500);
        chosen.v = 2048;       // the player picks a size while the guard holds
        k.commit(1500);
        assert chosen.v != 2048 : "still trimming";
        k.commit(-1);
        assert cooking.v == 1 : "an unreadable value changes nothing";
    }

    /** Viewpoint's pools start without a limit (Long.MAX_VALUE); a pool whose size the player raised meanwhile must not stay cut either. */
    static void trimGivesBackTheLimitItFound() {
        for (boolean picked : new boolean[] {false, true}) {
            long[] limit = {Long.MAX_VALUE};
            Fake chosen = new Fake(1024, 128, 4096, 64);
            VpKnobs.Trim pool = new VpKnobs.Trim(chosen, () -> 400L << 20, v -> limit[0] = v, () -> limit[0]);
            pool.trim();
            pool.trim();
            assert limit[0] == 512L << 20 : limit[0];
            if (picked) chosen.v = 2048;
            pool.restore();
            assert limit[0] == Long.MAX_VALUE : "the limit it found, player's pick " + picked + ": " + limit[0];
            assert chosen.v == (picked ? 2048 : 1024) : chosen.v;
        }
    }

    /** G14: throttle 1/2 scale the pacing levers, never raise, floors hold; a save sees baselines; restore resets the throttle. */
    static void throttleLevers() throws Exception {
        VpKnobs k = new VpKnobs(journal());
        Fake build = new Fake(7.3f, 1, 20, 0.1f), budget = new Fake(4f, 1, 20, 0.1f), other = new Fake(40, 0, 100, 1);
        k.bind(spec("ChunkBuilds.BUILD_MAX"), build);
        k.bind(spec("FarWorld.BUDGET"), budget);
        k.bind(spec("Corpses.MOST"), other);
        k.tier(5);
        float reducedBuild = build.v, reducedBudget = budget.v, reducedOther = other.v;
        k.throttle(2);
        assert build.v == 2f : "throttle 2 floors BUILD_MAX at 2 (4.465 x 0.4 < 2): " + build.v;
        assert budget.v <= reducedBudget : "the lever never raises: " + budget.v;
        assert other.v == reducedOther : "corpses has no lever: unchanged by the throttle";
        assert VpKnobs.throttled(10, 0.6f, 3.5f) == 6;
        assert VpKnobs.throttled(5, 0.6f, 3.5f) == 3.5f : "floor, never a raise";
        assert VpKnobs.throttled(2, 0.6f, 3.5f) == 2 : "floor never raises";
        k.beforeSave();
        assert build.v == 7.3f && budget.v == 4f : "a save sees the player's values while throttled";
        k.afterSave();
        assert build.v == 2f : "the throttle survives a save cycle";
        k.restore();
        assert build.v == 7.3f && budget.v == 4f : "restore resets the throttle level too";
    }

    private static String jarArg() { return System.getenv().getOrDefault("VPJAR", ""); }
}
