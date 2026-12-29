package pzbutter;

final class UnitTest {
    static void run() {

        try {
            partFollowsUnit();
            retiredLinesIgnored();
            fixAlwaysOn();
            sideStillApplies();
            partFailureStaysLocal();
            modCompatForcesUnit();
            everyKeyHasUnitOrRole();
            componentsWorkWithUnitsOff();
            crashersStayOff();
            hiddenParamIsFileProof();
            auditKeysStartOff();
            devValuesWin();
            unforcedReadLeavesForcesAlone();
        } finally {

            Side.forTest(false, false);
            Settings.load(SelfTest.writeRaw("enabled=true\n"));
        }
    }

    private static void devValuesWin() {
        assert Settings.devOn("a,vboBatchKb=256,b=x=y").equals(java.util.Map.of("a", "true", "vboBatchKb", "256", "b", "x=y")) : Settings.devOn("a,vboBatchKb=256,b=x=y");
        Settings.load(SelfTest.writeRaw("enabled=true\ncutaway=false\n"));
        String num = Integer.toString(Keys.BY_NAME.get("bakeFrameBudget").max());
        try {
            Settings.devValuesForTest(java.util.Map.of("roofHideSpatial", "true", "bakeFrameBudget", num));
            assert Settings.flag("roofHideSpatial") : "the named part is on although its unit is off";
            assert !Settings.flag("cutaway") : "its unit is untouched";
            assert Settings.num("bakeFrameBudget") == Integer.parseInt(num) : "a param number is honoured";
            Settings.force(java.util.List.of("roofHideSpatial"));
            assert !Settings.flag("roofHideSpatial") : "a forced key stays off";
            Settings.load(SelfTest.writeRaw("enabled=false\n"));
            assert !Settings.flag("roofHideSpatial") : "a closed gate wins";
        } finally {
            Settings.devValuesForTest(java.util.Map.of());
        }
        Settings.load(SelfTest.writeRaw("enabled=true\ncutaway=false\n"));
        assert !Settings.flag("roofHideSpatial") : "an empty map restores the player's rules";
    }

    private static void unforcedReadLeavesForcesAlone() {
        Settings.load(SelfTest.writeRaw("enabled=true\n"));
        Settings.force(java.util.List.of("cutaway"));
        assert Settings.effectiveUnforced("cutaway").equals("true") : "the force is set aside";
        assert Settings.effectiveUnforced("roofHideSpatial").equals("true") : "a part asks its unit the same way";
        var leaked = new java.util.concurrent.atomic.AtomicBoolean();
        Thread reader = new Thread(() -> { while (!Thread.currentThread().isInterrupted()) if (Settings.flag("cutaway")) leaked.set(true); });
        reader.start();
        for (int i = 0; i < 20_000; i++) Settings.effectiveUnforced("cutaway");
        reader.interrupt();
        try { reader.join(); } catch (InterruptedException e) { throw new AssertionError(e); }
        assert !leaked.get() : "another thread saw the forced key as on";
        Settings.load(SelfTest.writeRaw("enabled=true\n"));
    }

    private static void partFollowsUnit() {
        Settings.load(SelfTest.writeRaw("enabled=true\ncutaway=false\n"));
        assert !Settings.flag("roofHideSpatial") : "unit off: its part is off";
        assert Settings.flag("lightInfoOncePerFrame") : "another unit is untouched";
        Settings.load(SelfTest.writeRaw("enabled=true\ncutaway=true\n"));
        assert Settings.flag("roofHideSpatial") : "unit on: its part is on";
        assert Unit.of("roofHideSpatial") == Unit.CUTAWAY && Unit.CUTAWAY.key().equals("cutaway") && Unit.LUABUDGET.key().equals("luaBudget");
    }

    private static void retiredLinesIgnored() {
        Settings.load(SelfTest.writeRaw("enabled=true\nroofHideSpatial=false\nbakeFrameBudget=3\n"));
        assert Settings.flag("roofHideSpatial") : "a part line is ignored while its unit is on";
        assert Settings.num("bakeFrameBudget") == Integer.parseInt(Keys.BY_NAME.get("bakeFrameBudget").dflt()) : "a param stays its constant";
    }

    private static void fixAlwaysOn() {
        Settings.load(SelfTest.writeRaw("enabled=true\nelectricityLevelRange=false\n"));
        assert Settings.flag("electricityLevelRange");
    }

    private static void sideStillApplies() {
        Settings.load(SelfTest.writeRaw("enabled=true\n"));
        Side.forTest(true, false);
        try {
            assert Settings.flag("cutaway") : "a unit switch answers on the server";
            assert !Settings.flag("roofHideSpatial") : "a CLIENT part stays off on a server";
        } finally { Side.forTest(false, false); }
    }

    private static void partFailureStaysLocal() {
        Settings.load(SelfTest.writeRaw("enabled=true\n"));
        Guard a = new Guard("roofHideSpatial"), b = new Guard("windGate");
        a.arm(); b.arm();
        assert a.on && b.on;
        java.io.PrintStream saved = System.out;
        System.setOut(new java.io.PrintStream(java.io.OutputStream.nullOutputStream()));
        try { for (int i = 0; i < 5; i++) a.fail(new RuntimeException("x")); } finally { System.setOut(saved); }
        assert !a.on && b.on : "five failures switch off that part only";
        Guard.ALL.remove(a); Guard.ALL.remove(b);
    }

    /** A hidden role=param key cannot be switched on from the file: its line and its overrides token are dropped on load (-Dpzbutter.devOn=key is the dev route). */
    private static void hiddenParamIsFileProof() {
        Settings.load(SelfTest.writeRaw("enabled=true\ndefaultsRev=10\nluaZombieLod=true\n"));
        assert !Settings.flag("luaZombieLod") : "a param's own line is dropped";
        Settings.load(SelfTest.writeRaw("enabled=true\ndefaultsRev=10\noverrides=+luaZombieLod\n"));
        assert !Settings.flag("luaZombieLod") : "a param's overrides token is dropped";
        Settings.load(SelfTest.writeRaw("enabled=true\n"));
    }

    /** A key of the 42.23 audit waves is off on a fresh file until an in-game run measures it (index plan rule 7); those measured in groups on 2026-12-29 (D-080) are on and left this list. */
    private static void auditKeysStartOff() {
        String[] keys = {"processItemsFast", "deadBodyFast", "metaGridBounds", "basementsFast", "missingFileFast", "debugDumpSkip", "fontReuse", "xmlDirectUnmarshal", "vehicleSaveBatch", "physicsMeshEarly", "worldMapFast", "translatorFast", "xmlShareFast",
                "pathSlashNoRegex", "scriptHeaderFast", "natureFindFast", "cutawayNoRegex", "regionWorkerFast", "lightCheckFast", "visPolyOrphan", "fboPoolTrimFix", "sqliteWal"};
        Settings.load(SelfTest.writeRaw("enabled=true\n"));
        for (String k : keys) assert !Settings.flag(k) : k + " must start off";
        Settings.load(SelfTest.writeRaw("enabled=true\noverrides=+" + String.join(" +", keys) + "\n"));
        for (String k : keys) assert Settings.flag(k) : k + " must still switch on from the file (an A/B arm needs it)";
        Settings.load(SelfTest.writeRaw("enabled=true\n"));
    }

    /** mipmapArrays crashed the game: its unit being on does not turn it on; an override still can (inputLatch left this list: on by default since defaultsRev 10). */
    private static void crashersStayOff() {
        Settings.load(SelfTest.writeRaw("enabled=true\n"));
        assert !Settings.flag("mipmapArrays") && Settings.flag("uniformCache") : "mipmapArrays is off by default while its unit is on";
        Settings.load(SelfTest.writeRaw("enabled=true\noverrides=+mipmapArrays\n"));
        assert Settings.flag("mipmapArrays") : "an override still turns it on for an investigation";
        Settings.load(SelfTest.writeRaw("enabled=true\n"));
    }

    /** Merged patches depend on components, not on units: with every unit off, the frame clock still counts and the budget still serves. */
    private static void componentsWorkWithUnitsOff() {
        StringBuilder s = new StringBuilder("enabled=true\n");
        for (Unit u : Unit.values()) s.append(u.key()).append("=false\n");
        Settings.load(SelfTest.writeRaw(s.toString()));
        boolean wasOn = FrameClock.on;
        long no = FrameClock.frameNo;
        try {
            FrameClock.on = true;
            FrameClock.end(16_000_000L, 5_000_000L, 5_000_000L);
            assert FrameClock.frameNo == no + 1 : "one frame through the clock moves frameNo by 1 with every unit off";
            FrameBudget.resetForTest();
            FrameBudget.frameStart(System.nanoTime());
            assert FrameBudget.take(FrameBudget.Lane.BAKE, 1) : "an empty frame serves the first lane";
        } finally {
            FrameClock.on = wasOn;
            FrameBudget.resetForTest();
            Settings.load(SelfTest.writeRaw("enabled=true\n"));
        }
    }

    private static void modCompatForcesUnit() {
        Settings.load(SelfTest.writeRaw("enabled=true\n"));
        Settings.force(java.util.List.of("cutaway"));
        try {
            assert !Settings.flag("roofHideSpatial") && !Settings.flag("windGate") : "forced unit switches off its parts";
            assert Settings.flag("lightInfoOncePerFrame") : "only the forced unit goes off";
        } finally { Settings.unforce("cutaway"); }
    }

    private static void everyKeyHasUnitOrRole() {
        for (Keys.Key k : Keys.BY_NAME.values()) {
            if (k.kind() != Keys.Kind.SPEEDUP && k.kind() != Keys.Kind.TRADEOFF) continue;
            if (k.name().equals("luaBudget")) continue;   // the unit switch itself; an option of the fixes group has no unit (it is its own switch)
            boolean fix = k.role() == Keys.Role.FIX, comp = k.role() == Keys.Role.COMPONENT;
            assert k.unit() != null || fix || comp || k.role() == Keys.Role.TOP || k.role() == Keys.Role.OPTION : k.name() + " has no unit or role";
        }
    }
}
