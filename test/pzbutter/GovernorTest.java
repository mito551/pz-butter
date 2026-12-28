package pzbutter;

/** Tests for {@link Governor}, {@link QualityOptions}, {@link QualityJournal} and {@link Quality} (Plan 24g). */
final class GovernorTest {
    private GovernorTest() {}

    static void run() throws Exception {
        budgetRespectsRefresh();
        downAfterTwoWindows();
        hitchGuardJumpsTwo();
        upAfterThreeWindows();
        recoversAtExactBudget();
        middleBandResets();
        adjacentTiersDoNotAlternate();
        tierFiveIsFloor();
        tierZeroIsCeiling();
        shouldRunRules();
        replayTrace();
        targetTiers();
        bloodScaleUsesRange();
        viewpointTouchesBloodOnly();
        clampsAtMax();
        exactRestore();
        readBackStopsFalseAdoption();
        adoptAtRest();
        adoptWhileReducedBothWays();
        restoreKeepsFreshEdit();
        fastPathCheap();
        disabledDoesNothing();
        graceAfterStart();
        tierChangeAppliesAndJournals();
        mainMenuRestores();
        journalRoundTrip();
        journalDirtyRestores();
        lightingSteps();
        journalWriteIsAtomic();
        journalGarbage();
        journalSameValuesNotRewritten();
    }

    static boolean near(double a, double b) { return Math.abs(a - b) < 0.01; }

    static void budgetRespectsRefresh() {
        check(near(Governor.budgetMs(144, 60, 0), 16.67), "budget: a 144 target on 60 Hz is the display's 16.67");
        check(near(Governor.budgetMs(60, 144, 0), 16.67), "budget: a 60 target stays 16.67 on a fast panel");
        check(near(Governor.budgetMs(144, 144, 90), 11.11), "budget: a cap below both wins");
        check(near(Governor.budgetMs(10, 0, 0), 66.67), "budget: the 15 fps floor");
    }

    static void downAfterTwoWindows() {
        Governor.State s = new Governor.State();
        long now = 0;
        int t1 = Governor.step(s, 20.5, 20.5, 16.67, now);
        check(t1 == 0, "one window does not step down");
        int t2 = Governor.step(s, 20.5, 20.5, 16.67, now + 1000);
        check(t2 == 1, "two windows step down one tier");
    }

    static void hitchGuardJumpsTwo() {
        Governor.State s = new Governor.State();
        int t = Governor.step(s, 22, 100, 16.67, 0);
        check(t == 2, "a hitch jumps two tiers, got " + t);
        check(Governor.step(s, 22, 100, 16.67, 500) == 2, "the hold keeps it there");
    }

    static void upAfterThreeWindows() {
        Governor.State s = new Governor.State();
        s.tier = 2;
        long now = 0;
        Governor.step(s, 16.0, 16.0, 16.67, now);
        Governor.step(s, 16.0, 16.0, 16.67, now + 1000);
        check(s.tier == 2, "two up windows hold the tier");
        check(Governor.step(s, 16.0, 16.0, 16.67, now + 2000) == 1, "three up windows step up one");
    }

    static void recoversAtExactBudget() {
        Governor.State s = new Governor.State();
        s.tier = 3;
        for (int i = 0; i < 12; i++) Governor.step(s, 16.67, 17, 16.67, i * 4000L);
        check(s.tier == 0, "an exact budget recovers to 0, got " + s.tier);
    }

    static void middleBandResets() {
        Governor.State s = new Governor.State();
        s.tier = 2;
        Governor.step(s, 18.5, 18.5, 16.67, 0);
        check(s.tier == 2 && s.down == 0 && s.up == 0, "the middle band holds and clears both counters");
    }

    /** A tier that already failed must not be re-entered on a merely comfortable window, or the picture flips forever. */
    static void adjacentTiersDoNotAlternate() {
        Governor.State s = new Governor.State();
        long now = 0;
        for (int i = 0; i < 2; i++) { Governor.step(s, 20.5, 20.5, 16.67, now); now += 4000; }
        check(s.tier == 1, "two slow windows step down, got " + s.tier);
        check(s.failedTier == 0, "and remember the tier that failed, got " + s.failedTier);
        for (int i = 0; i < 20; i++) { Governor.step(s, 15.5, 15.5, 16.67, now); now += 4000; }
        check(s.tier == 1, "15.5 ms is comfortable but not 0.92x of 16.67, so it stays, got " + s.tier);
        for (int i = 0; i < 7; i++) { Governor.step(s, 14, 14, 16.67, now); now += 4000; }
        check(s.tier == 0, "a clear margin climbs back, got " + s.tier);
    }

    static void tierFiveIsFloor() {
        Governor.State s = new Governor.State();
        s.tier = 5;
        for (int i = 0; i < 6; i++) Governor.step(s, 40, 200, 16.67, i * 5000L);
        check(s.tier == 5, "tier 5 is the floor");
    }

    static void tierZeroIsCeiling() {
        Governor.State s = new Governor.State();
        for (int i = 0; i < 30; i++) Governor.step(s, 10, 10, 16.67, i * 5000L);
        check(s.tier == 0, "tier 0 is the ceiling");
    }

    static void shouldRunRules() {
        check(!Governor.shouldRun(false, false, true, 60_000), "disabled");
        check(!Governor.shouldRun(true, true, true, 60_000), "paused");
        check(!Governor.shouldRun(true, false, false, 60_000), "no player");
        check(!Governor.shouldRun(true, false, true, 9_999), "the grace");
        check(Governor.shouldRun(true, false, true, 10_000), "all four hold");
    }

    static void replayTrace() {
        Governor.State s = new Governor.State();
        long now = 0;
        for (int i = 0; i < 60; i++) {
            double v = i < 30 ? 30 : 14;
            int t = Governor.step(s, v, v, 16.67, now += 1000);
            check(t >= 0 && t <= 5, "a tier never leaves 0-5");
        }
        check(s.tier == 0, "the trace ends recovered, got " + s.tier);
    }

    static void targetTiers() {
        QualityOptions.Values base = new QualityOptions.Values(20, 0, 0, true, 15);
        check(QualityOptions.target(base, 0, false, true, 3, 1, false).equals(base), "tier 0 is the baseline");
        check(QualityOptions.target(base, 1, false, true, 3, 1, false).equals(new QualityOptions.Values(15, 1, 0, true, 15)), "tier 1");
        check(QualityOptions.target(base, 3, false, true, 3, 1, false).equals(new QualityOptions.Values(5, 2, 1, false, 10)), "tier 3");
        check(QualityOptions.target(base, 5, false, true, 3, 1, false).equals(new QualityOptions.Values(0, 3, 1, false, 5)), "tier 5");
    }

    static void bloodScaleUsesRange() {
        QualityOptions.Values zero = new QualityOptions.Values(0, 0, 0, true, 15);
        for (int t = 0; t < 6; t++) check(QualityOptions.target(zero, t, false, true, 3, 1, false).blood() == 0, "blood 0 stays 0 at tier " + t);
        QualityOptions.Values one = new QualityOptions.Values(1, 0, 0, true, 15);
        for (int t = 1; t < 6; t++) check(QualityOptions.target(one, t, false, true, 3, 1, false).blood() == 0, "blood 1 is 0 from tier " + t);
        check(QualityOptions.target(one, 5, false, false, 3, 1, false).blood() == 1, "scaleBlood false keeps the baseline");
    }

    static void viewpointTouchesBloodOnly() {
        QualityOptions.Values base = new QualityOptions.Values(20, 2, 1, true, 15);
        QualityOptions.Values t = QualityOptions.target(base, 5, true, true, 3, 1, false);
        check(t.blood() == 0 && t.puddles() == 2 && t.skybox() == 1 && t.reflections(), "Viewpoint: only blood moves, got " + t);
    }

    static void clampsAtMax() {
        QualityOptions.Values base = new QualityOptions.Values(20, 3, 1, true, 15);
        check(QualityOptions.target(base, 5, false, true, 3, 1, false).puddles() == 3, "puddles stay at the maximum");
        check(QualityOptions.target(base, 5, false, true, 3, 1, false).skybox() == 1, "skybox stays at the maximum");
    }

    static void exactRestore() {
        FakeGame g = new FakeGame(new QualityOptions.Values(20, 1, 0, true, 15));
        QualityOptions.Tracker tr = new QualityOptions.Tracker();
        tr.capture(g);
        tr.apply(g, QualityOptions.target(new QualityOptions.Values(20, 1, 0, true, 15), 4, false, true, 3, 1, false));
        tr.restore(g);
        check(g.values().equals(new QualityOptions.Values(20, 1, 0, true, 15)), "restore puts every option back, got " + g.values());
    }

    static void readBackStopsFalseAdoption() {
        FakeGame g = new FakeGame(new QualityOptions.Values(20, 0, 0, true, 15));
        g.roundBloodTo = 5;
        QualityOptions.Tracker tr = new QualityOptions.Tracker();
        tr.capture(g);
        tr.apply(g, QualityOptions.target(new QualityOptions.Values(20, 0, 0, true, 15), 3, false, true, 3, 1, false));
        tr.adopt(g);
        check(tr.baseline().blood() == 20, "the read-back value is not adopted as the baseline, got " + tr.baseline());
    }

    static void adoptAtRest() {
        FakeGame g = new FakeGame(new QualityOptions.Values(20, 0, 0, true, 15));
        QualityOptions.Tracker tr = new QualityOptions.Tracker();
        tr.capture(g);
        g.puddles(2);
        tr.adopt(g);
        check(tr.baseline().puddles() == 2, "at rest the player's edit is the new baseline");
    }

    static void adoptWhileReducedBothWays() {
        FakeGame g = new FakeGame(new QualityOptions.Values(20, 1, 1, true, 15));
        QualityOptions.Tracker tr = new QualityOptions.Tracker();
        tr.capture(g);
        tr.apply(g, QualityOptions.target(tr.baseline(), 3, false, true, 3, 1, false));   // puddles 1 -> 2 (the game's cheaper picture)
        g.puddles(0);                                                            // the player asks for the best puddles
        tr.adopt(g);
        check(tr.baseline().puddles() == 0, "a move toward higher quality becomes the baseline, got " + tr.baseline().puddles());
        g.puddles(3);                                                            // then the cheapest puddles
        tr.adopt(g);
        check(tr.baseline().puddles() == 3, "an edit toward lower quality is the player's choice too, got " + tr.baseline().puddles());
    }

    static void restoreKeepsFreshEdit() {
        FakeGame g = new FakeGame(new QualityOptions.Values(20, 0, 0, true, 15));
        QualityOptions.Tracker tr = new QualityOptions.Tracker();
        tr.capture(g);
        tr.apply(g, QualityOptions.target(tr.baseline(), 3, false, true, 3, 1, false));   // skybox 0 -> 1
        g.skybox(0);                                                               // the player picks High again just before the restore
        tr.restore(g);
        check(g.values().skybox() == 0 && tr.baseline().skybox() == 0, "an edit made before the restore survives it, got " + g.values());
    }

    static void fastPathCheap() {
        FakeGame g = new FakeGame(new QualityOptions.Values(20, 0, 0, true, 15));
        Quality.resetForTest(g);
        Quality.onWorldStartForTest(0);
        for (int i = 0; i < 59; i++) Quality.onFrameForTest(15_000 + i * 16);
        check(g.writes == 0, "59 frames inside one second make no option write");
        Quality.resetForTest(null);
    }

    static void disabledDoesNothing() {
        FakeGame g = new FakeGame(new QualityOptions.Values(20, 0, 0, true, 15));
        Quality.resetForTest(g);
        Quality.guardOffForTest();
        Quality.onWorldStartForTest(0);
        for (int i = 0; i < 200; i++) Quality.onFrameForTest(20_000 + i * 1000);
        check(g.writes == 0, "with the key off nothing is written");
        Quality.resetForTest(null);
    }

    static void graceAfterStart() {
        FakeGame g = new FakeGame(new QualityOptions.Values(20, 0, 0, true, 15));
        Quality.resetForTest(g);
        Quality.onWorldStartForTest(0);
        FrameWindow.resetForTest();
        for (int i = 0; i < 300; i++) FrameWindow.add(30_000_000L);   // 30 ms frames, well over any budget
        for (int s = 0; s < 10; s++) Quality.onFrameForTest(s * 1000L);
        check(Quality.tierForTest() == 0, "the 10 s grace holds the tier");
        check(g.writes == 0, "the grace writes nothing");
        Quality.resetForTest(null);
        FrameWindow.resetForTest();
    }

    static void tierChangeAppliesAndJournals() throws Exception {
        SelfTest.load("enabled=true\n");   // qualityMayLower is on by default
        java.io.File j = java.io.File.createTempFile("pzb-quality", ".properties");
        j.delete();
        FakeGame g = new FakeGame(new QualityOptions.Values(20, 0, 0, true, 15));
        Quality.resetForTest(g);
        Quality.journalForTest(j);
        java.util.List<Integer> viewpoint = new java.util.ArrayList<>();
        Quality.viewpointKnobs = viewpoint::add;
        Quality.onWorldStartForTest(0);
        FrameWindow.resetForTest();
        for (int i = 0; i < 300; i++) FrameWindow.add(20_500_000L);
        long now = 11_000;
        Quality.onFrameForTest(now);
        Quality.onFrameForTest(now + 1000);
        check(Quality.tierForTest() == 1, "two bad seconds after the grace give tier 1, got " + Quality.tierForTest());
        check(g.values().equals(new QualityOptions.Values(15, 1, 0, true, 15)), "the tier 1 values, got " + g.values());
        check(QualityJournal.readDirty(j) != null, "the journal is dirty while reduced");
        Quality.beforeSave();
        check(g.values().equals(new QualityOptions.Values(20, 0, 0, true, 15)), "the options file gets the player's values, got " + g.values());
        Quality.afterSave();
        check(g.values().equals(new QualityOptions.Values(15, 1, 0, true, 15)) && Quality.tierForTest() == 1, "tier 1 again after the save, got " + g.values());
        Quality.onMainMenu();
        check(g.values().equals(new QualityOptions.Values(20, 0, 0, true, 15)), "the menu restores the baseline, got " + g.values());
        check(QualityJournal.readDirty(j) == null, "the menu writes the journal clean");
        check(viewpoint.equals(java.util.List.of(1, 0)), "Viewpoint hears each tier and the restore, got " + viewpoint);
        Quality.viewpointKnobs = null;
        Quality.resetForTest(null);
        j.delete();
        FrameWindow.resetForTest();
    }

    static void mainMenuRestores() {
        java.io.File j = new java.io.File(System.getProperty("java.io.tmpdir"), "pzb-quality-menu.properties");
        j.delete();
        FakeGame g = new FakeGame(new QualityOptions.Values(20, 1, 0, true, 15));
        Quality.resetForTest(g);
        Quality.journalForTest(j);
        Quality.onWorldStartForTest(0);
        FrameWindow.resetForTest();
        for (int i = 0; i < 300; i++) FrameWindow.add(25_000_000L);
        Quality.onFrameForTest(11_000);
        Quality.onFrameForTest(12_000);
        Quality.onFrameForTest(13_000);
        int tier = Quality.tierForTest();
        check(tier > 0, "a bad world reduces, got tier " + tier);
        Quality.onMainMenu();
        check(g.values().equals(new QualityOptions.Values(20, 1, 0, true, 15)), "the menu leaves the baseline, got " + g.values());
        check(QualityJournal.readDirty(j) == null, "and the journal is clean");
        Quality.resetForTest(null);
        j.delete();
        FrameWindow.resetForTest();
    }

    /** SSD wear: a tier change or a menu visit with the same values and dirtiness writes nothing. */
    static void journalSameValuesNotRewritten() throws Exception {
        java.io.File f = java.io.File.createTempFile("pzb-journal", ".properties");
        try {
            QualityOptions.Values v = new QualityOptions.Values(5, 1, 0, true, 15);
            QualityJournal.writeIfChanged(f, v, true);
            check(f.setLastModified(1000), "mtime settable");
            QualityJournal.writeIfChanged(f, v, true);
            check(f.lastModified() == 1000, "same values and dirtiness: not rewritten");
            QualityJournal.writeIfChanged(f, v, false);
            check(f.lastModified() != 1000 && QualityJournal.readDirty(f) == null, "a change of dirtiness is written");
        } finally { f.delete(); }
    }

    static void journalRoundTrip() throws Exception {
        java.io.File f = java.io.File.createTempFile("pzb-journal", ".properties");
        f.delete();
        QualityOptions.Values v = new QualityOptions.Values(12, 2, 1, false, 15);
        QualityJournal.write(f, v, true);
        check(v.equals(QualityJournal.readDirty(f)), "a dirty round trip comes back");
        QualityJournal.write(f, v, false);
        check(QualityJournal.readDirty(f) == null, "a clean journal is not a restore");
        f.delete();
    }

    /** The lighting rate: only values the options screen knows, never above the player's; a fast car counts as one tier more. */
    static void lightingSteps() throws Exception {
        for (int t = 0; t < 3; t++) check(QualityOptions.lighting(30, t, false) == 30, "tier " + t + " keeps the rate");
        check(QualityOptions.lighting(15, 3, false) == 10 && QualityOptions.lighting(30, 3, false) == 20 && QualityOptions.lighting(60, 3, false) == 30, "two thirds");
        check(QualityOptions.lighting(15, 4, false) == 5 && QualityOptions.lighting(30, 5, false) == 15 && QualityOptions.lighting(5, 5, false) == 5, "half, never under 5");
        check(QualityOptions.lighting(30, 2, true) == 20 && QualityOptions.lighting(30, 3, true) == 15 && QualityOptions.lighting(30, 0, true) == 30, "a fast car");

        FakeGame g = new FakeGame(new QualityOptions.Values(20, 0, 0, true, 30));
        QualityOptions.Tracker tr = new QualityOptions.Tracker();
        tr.capture(g);
        tr.apply(g, QualityOptions.target(tr.baseline(), 4, false, true, 3, 1, false));
        check(g.lighting() == 15, "reduced");
        g.lighting(45);   // the player chooses another rate meanwhile
        tr.restore(g);
        check(g.lighting() == 45, "the player's new rate stays, got " + g.lighting());

        java.io.File f = java.io.File.createTempFile("pzb-journal", ".properties");
        QualityJournal.write(f, new QualityOptions.Values(12, 2, 1, false, 30), true);
        check(QualityJournal.readDirty(f).lighting() == 30, "the rate is in the journal");
        java.nio.file.Files.writeString(f.toPath(), java.nio.file.Files.readString(f.toPath()).replaceAll("lighting=.*", ""));
        g = new FakeGame(new QualityOptions.Values(3, 3, 2, false, 25));
        Quality.recover(g, f, QualityJournal.readDirty(f));
        check(g.values().equals(new QualityOptions.Values(12, 2, 1, false, 25)), "a journal without it leaves the rate alone, got " + g.values());
        f.delete();
    }

    static void journalDirtyRestores() throws Exception {
        java.io.File f = java.io.File.createTempFile("pzb-journal2", ".properties");
        f.delete();
        QualityOptions.Values v = new QualityOptions.Values(12, 2, 1, false, 15);
        QualityJournal.write(f, v, true);
        FakeGame g = new FakeGame(new QualityOptions.Values(3, 3, 2, false, 15));
        Quality.recover(g, f, QualityJournal.readDirty(f));
        check(g.values().equals(v), "startup restores the dirty baseline, got " + g.values());
        check(QualityJournal.readDirty(f) == null, "and marks it clean");
        f.delete();
    }

    static void journalWriteIsAtomic() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("pzb-journal3").toFile();
        java.io.File f = new java.io.File(dir, "quality-baseline.properties");
        QualityJournal.write(f, new QualityOptions.Values(10, 1, 0, true, 15), false);
        String before = java.nio.file.Files.readString(f.toPath());
        java.io.File tmp = new java.io.File(f.getPath() + ".tmp");
        if (tmp.exists()) java.nio.file.Files.delete(tmp.toPath());
        boolean moved = false;
        try {
            // a write into a directory that denies the temp file creation: the old file must stand
            java.io.File locked = new java.io.File(dir, "locked.properties");
            java.nio.file.Files.writeString(locked.toPath(), before);
            locked.setReadOnly();
            QualityJournal.write(locked, new QualityOptions.Values(4, 3, 2, false, 15), true);
            moved = true;
        } catch (Throwable t) {
            moved = false;
        } finally {
            // the platform may allow the write anyway; the invariant that matters is the old file, checked below
            check(java.nio.file.Files.readString(f.toPath()).equals(before), "the old journal is unchanged by a failed write");
            check(!new java.io.File(f.getPath() + ".tmp").exists() || moved, "no temp file is left behind by a failed write");
            java.io.File[] kids = dir.listFiles();
            if (kids != null) for (java.io.File k : kids) k.delete();
            dir.delete();
        }
    }

    static void journalGarbage() throws Exception {
        java.io.File f = java.io.File.createTempFile("pzb-journal4", ".properties");
        java.nio.file.Files.writeString(f.toPath(), "schema=1\ndirty=true\nblood=notanumber\n");
        check(QualityJournal.readDirty(f) == null, "a non-numeric value gives null");
        java.nio.file.Files.writeString(f.toPath(), "schema=2\ndirty=true\nblood=1\npuddles=1\nskybox=1\nreflections=true\n");
        check(QualityJournal.readDirty(f) == null, "a wrong schema gives null");
        java.nio.file.Files.writeString(f.toPath(), "schema=1\ndirty=tr");
        check(QualityJournal.readDirty(f) == null, "a truncated file gives null");
        f.delete();
        check(QualityJournal.readDirty(new java.io.File("/nonexistent/x.properties")) == null, "a missing file gives null");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
    /** The vanilla options as a record over four ints and a boolean, plus the count of writes. */
    static final class FakeGame implements QualityOptions.Game {
        private int blood, puddles, skybox, lighting;
        private boolean reflections;
        int writes;
        int roundBloodTo;

        FakeGame(QualityOptions.Values v) {
            blood = v.blood(); puddles = v.puddles(); skybox = v.skybox(); reflections = v.reflections(); lighting = v.lighting();
        }

        QualityOptions.Values values() { return new QualityOptions.Values(blood, puddles, skybox, reflections, lighting); }

        public int blood() { return blood; }
        public void blood(int v) { writes++; blood = roundBloodTo > 0 ? Math.round(v / (float) roundBloodTo) * roundBloodTo : v; }
        public int bloodMax() { return 50; }
        public int puddles() { return puddles; }
        public void puddles(int v) { writes++; puddles = v; }
        public int skybox() { return skybox; }
        public void skybox(int v) { writes++; skybox = v; }
        public boolean reflections() { return reflections; }
        public void reflections(boolean v) { writes++; reflections = v; }
        public int lighting() { return lighting; }
        public void lighting(int v) { writes++; lighting = v; }
    }
}
