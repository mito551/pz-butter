package pzbutter;

import se.krka.kahlua.vm.Prototype;

/** Plan 3a (Lua and light UI) checks. Run from SelfTest.main; failures are AssertionErrors. */
final class LuaUiTest {
    private LuaUiTest() {}

    static void run() throws Exception {
        luaUiDefaultsOn();
        emptyClosureOnlyBareReturn();
        timingTopTen();
        timingEndToEndStackSlowFrameAndReport();
        internWalksTree();
        staggerEveryWindowWithin100ms();
        staggerForgetsClosedWindows();
        textWidthCacheHit();
        textWidthCacheBounded();
        textWidthCacheClearedOnFontReload();
        streetMemoClearedOnViewChange();
        streetIndexMatchesIndexOf();
        streetCacheReusedWhileViewSame();
        visitedRowsSameBytes();
        uiLuaFastKeepsBackpacksCurrent();
        translatorPlainText();
        uiElementUpdateSkip();
        uiTimingSelfExcludesChildren();
        uiTimingBalancedAfterThrow();
        uiTimingDeepNesting();
        uiTimingDrawsNeverNegative();
        uiTimingGroupsByName();
        uiTimingNameWithoutLuaTable();
        uiTimingReport();
        uiTimingReportRest();
        uiTimingFirstWindowStartsClean();
        uiTimingPickFile();
        uiTimingOffByDefault();
    }

    // crafting, building and vehicle code read inventoryPage.backpacks while the page is hidden, so it is never skipped
    static void uiLuaFastKeepsBackpacksCurrent() {
        String lua = DeliveryTest.readAll(new java.io.File(System.getProperty("user.dir"), "mod/PZButter/42/media/lua/client/PZButter/UiLuaFast.lua"));
        assert lua.contains("renderdetails");
        assert !lua.contains("refreshBackpacks");
    }

    // a street's length is kept for the projection's linear part; another zoom or rotation is a miss
    static void streetMemoClearedOnViewChange() {
        MapFast.clear();
        Object street = new Object();
        double[] view = {2, 0, 0, 2};
        assert MapFast.length(street, view) == null;
        MapFast.putLength(street, view, 123.5f);
        assert MapFast.length(street, view) == 123.5f;
        assert MapFast.length(street, new double[] {3, 0, 0, 3}) == null;
        assert MapFast.length(street, new double[] {2, 1, 0, 2}) == null;   // rotated / isometric
    }

    // the index map answers what ArrayList.indexOf answers, and is rebuilt for a changed list
    static void streetIndexMatchesIndexOf() {
        MapFast.clear();
        java.util.ArrayList<Object> list = new java.util.ArrayList<>();
        for (int i = 0; i < 50; i++) list.add(new Object());
        for (Object o : list) assert MapFast.indexOf(list, o) == list.indexOf(o);
        assert MapFast.indexOf(list, new Object()) == -1;
        Object added = new Object();
        list.add(0, added);
        MapFast.newSort();
        assert MapFast.indexOf(list, added) == 0 && MapFast.indexOf(list, list.get(10)) == 10;
    }

    // a label layout is rebuilt only when its view key changes or the street data is dirty
    static void streetCacheReusedWhileViewSame() {
        MapFast.clear();
        Object data = new Object();
        MapFast.ViewKey k = new MapFast.ViewKey(new double[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10}, new Object[] {"en", null});
        assert MapFast.shouldInit(data, k, false);
        assert !MapFast.shouldInit(data, new MapFast.ViewKey(new double[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10}, new Object[] {"en", null}), false);
        assert MapFast.shouldInit(data, k, true);   // dirty data always rebuilds
        assert MapFast.shouldInit(data, new MapFast.ViewKey(new double[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 11}, new Object[] {"en", null}), false);
        assert MapFast.shouldInit(new Object(), k, false);   // another render-data object has its own layout

        // the game clears the shared dirty flag in the first init; the other render-data objects still rebuild
        Object a = new Object(), b = new Object();
        assert MapFast.shouldInit(a, key(1), false) && MapFast.shouldInit(b, key(1), false);
        assert !MapFast.shouldInit(a, key(1), false) && !MapFast.shouldInit(b, key(1), false);
        assert MapFast.shouldInit(a, key(1), true);
        assert MapFast.shouldInit(b, key(1), false);
        assert !MapFast.shouldInit(a, key(1), false) && !MapFast.shouldInit(b, key(1), false);
    }

    static MapFast.ViewKey key(double v) { return new MapFast.ViewKey(new double[] {v}, new Object[] {"en"}); }

    // explored-area texture: the row-at-a-time fill writes exactly the bytes the per-byte fill writes, for any corner of the changed region, also over rows
    // like the one above and right after a wider or narrower fill
    static void visitedRowsSameBytes() {
        int w = 42, h = 32, span = 10;   // 40 x 30 squares, 4 in a byte
        java.util.Random r = new java.util.Random(7);
        for (int round = 0; round < 200; round++) {
            byte[] known = new byte[span * 30];
            if (round % 3 == 0) java.util.Arrays.fill(known, (byte) 0xAA);
            for (int k = r.nextInt(12); k > 0; k--) known[r.nextInt(known.length)] = (byte) r.nextInt();
            int x1 = r.nextInt(40), x2 = x1 + r.nextInt(40 - x1), y1 = r.nextInt(30), y2 = y1 + r.nextInt(30 - y1);
            java.nio.ByteBuffer a = java.nio.ByteBuffer.allocate(w * h * 4), b = java.nio.ByteBuffer.allocate(w * h * 4);
            for (int y = y1; y <= y2; y++) {   // reference: the game's loop
                a.position((1 + x1) * 4 + (1 + y) * w * 4);
                for (int x = x1; x <= x2; x++) {
                    int f = known[x / 4 + y * span] >> x % 4 * 2 & 3;
                    a.put((byte) ((f & 2) != 0 ? 0 : -1)); a.put((byte) ((f & 1) != 0 ? 0 : -1)); a.put((byte) -1); a.put((byte) -1);
                }
            }
            MapFast.fillRows(b, w, x1, x2, y1, y2, known, span);
            assert b.position() == 0 && java.util.Arrays.equals(a.array(), b.array()) : round;
        }
        java.nio.ByteBuffer none = java.nio.ByteBuffer.allocate(16);
        MapFast.fillRows(none, 2, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, new byte[0], span);
        assert java.util.Arrays.equals(none.array(), new byte[16]);
    }

    // a width stored for (font object, text) comes back; another font object or text is a miss
    static void textWidthCacheHit() {
        TextWidths.clear();
        Object font = new Object(), other = new Object();
        assert TextWidths.get(font, "Loot All") == null;
        TextWidths.put(font, "Loot All", 57);
        assert TextWidths.get(font, "Loot All") == 57;
        assert TextWidths.get(other, "Loot All") == null && TextWidths.get(font, "Loot all") == null;
    }

    // never more than MAX entries: when full it starts over
    static void textWidthCacheBounded() {
        TextWidths.clear();
        Object font = new Object();
        for (int i = 0; i <= TextWidths.MAX; i++) TextWidths.put(font, "label " + i, i);
        assert TextWidths.size() <= TextWidths.MAX : TextWidths.size();
    }

    // fonts reloaded (TextManager.Init): everything is dropped
    static void textWidthCacheClearedOnFontReload() {
        Object font = new Object();
        TextWidths.put(font, "x", 5);
        TextWidths.clear();
        assert TextWidths.size() == 0 && TextWidths.get(font, "x") == null;
    }

    // six windows over one second at 120 fps: each ticks ~10 times, never twice within 90 ms, and the six don't
    // all tick in the same frame (stock: all six in one frame every 100 ms)
    static void staggerEveryWindowWithin100ms() {
        UiTick.reset();
        Object[] w = new Object[6];
        for (int i = 0; i < w.length; i++) w[i] = new Object();
        int[] ticks = new int[w.length];
        long[] last = new long[w.length];
        java.util.Arrays.fill(last, -1_000_000);
        java.util.Set<Integer> framesWithTicks = new java.util.HashSet<>();
        for (int f = 0; f < 120; f++) {
            long now = 10_000 + f * 1000L / 120;
            for (int i = 0; i < w.length; i++) {
                if (!UiTick.decide(w[i], now)) continue;
                assert now - last[i] >= 90 || ticks[i] == 0 : "window " + i + " ticked twice within 90 ms";
                last[i] = now;
                ticks[i]++;
                framesWithTicks.add(f);
            }
        }
        for (int t : ticks) assert t >= 9 && t <= 11 : t;
        assert framesWithTicks.size() >= 50 : framesWithTicks.size();   // spread over frames, not bunched
    }

    // closed windows (unreachable) leave the stagger state
    static void staggerForgetsClosedWindows() {
        UiTick.reset();
        for (int i = 0; i < 50; i++) UiTick.decide(new Object(), 1000);
        for (int i = 0; i < 20 && UiTick.size() > 0; i++) { System.gc(); SelfTest.sleep(10); }
        assert UiTick.size() == 0 : UiTick.size();
    }


    // every String constant in a compiled chunk's prototype tree becomes the interned instance
    static void internWalksTree() {
        Prototype leaf = proto(0x0080001e), mid = proto(0x0080001e), root = proto(0x0080001e);
        leaf.constants = new Object[] {new String("update"), 1.0};
        mid.constants = new Object[] {new String("update"), new String("render")};
        root.constants = new Object[] {new String("render")};
        mid.prototypes = new Prototype[] {leaf};
        root.prototypes = new Prototype[] {mid};
        KahluaRuntime.internConstants(root);
        assert leaf.constants[0] == "update" && mid.constants[0] == "update" && mid.constants[1] == "render" && root.constants[0] == "render";
        assert leaf.constants[1].equals(1.0);
        KahluaRuntime.internConstants(null);   // no throw
    }

    // passed in game (Task 9, user 2026-10-21): on by default under the master switch; luaTiming stays off
    static void luaUiDefaultsOn() {
        java.io.File f = SelfTest.tmp("defaults3a.properties");
        f.delete();
        Settings.load(f);
        SelfTest.load(DeliveryTest.readAll(f).replace("enabled=false", "enabled=true"));
        for (String k : new String[] {"luaInternConstants", "luaSkipEmpty", "uiTickStagger", "textWidthCache",
                                      "uiLuaFast", "mapStreetMemo", "mapStreetCache", "mapVisitedFast"})
            assert Settings.flag(k) : k;
        assert !Settings.flag("luaTiming") && !Settings.flag("worldMapFilterReuse");
        // worldMapFilterReuse: only the same view, and never past the age limit
        assert MapFilterReuse.fresh(7, 0, 7, 99_000_000L);
        assert !MapFilterReuse.fresh(7, 0, 8, 1L) && !MapFilterReuse.fresh(7, 0, 7, 100_000_000L);
        UiTick.init(); TextWidths.init(); MapFast.init();   // the hooks' guards are live, not only the flags
        assert UiPatches.tickGuard.on && UiPatches.widthGuard.on && MapPatches.guard.on;
        SelfTest.load("enabled=false\n");
        assert !Settings.flag("luaInternConstants");
    }

    static Prototype proto(int... code) {
        Prototype p = new Prototype();
        p.code = code;
        return p;
    }

    // compiled by the game's Kahlua: function() end = { 0x0080001e } (RETURN A=0 B=1), whatever the parameters
    static void emptyClosureOnlyBareReturn() {
        assert KahluaRuntime.isEmpty(proto(0x0080001e));
        assert !KahluaRuntime.isEmpty(proto(0x00000001, 0x0080001e));                // local y = 1
        assert !KahluaRuntime.isEmpty(proto(0x0100001e));                            // return with a value (B=2)
        assert !KahluaRuntime.isEmpty(proto(0x00000001, 0x0100001e, 0x0080001e));    // return 1
        assert !KahluaRuntime.isEmpty(new Prototype()) && !KahluaRuntime.isEmpty(null);
    }

    // twelve handlers: the report keeps the ten slowest (ms per second), slowest first
    static void timingTopTen() {
        LuaTiming.Stat[] s = new LuaTiming.Stat[12];
        for (int i = 0; i < s.length; i++) {
            s[i] = new LuaTiming.Stat("media/lua/client/H" + i + ".lua", 10 + i, "OnTick");
            s[i].ns = (i + 1) * 1_000_000L;
            s[i].calls = 60;
        }
        java.util.List<String> lines = LuaTiming.reportLines(java.util.Arrays.asList(s), 60_000_000_000L);
        assert lines.size() == 10 : lines.size();
        assert lines.get(0).equals("[PZButter] lua:   0.200 ms/s  OnTick               60 calls  media/lua/client/H11.lua:21") : lines.get(0);
        assert lines.get(9).contains("H2.lua:12");
        // luaTimingTop raises the cut: all twelve, then a limit of 3
        assert LuaTiming.reportLines(java.util.Arrays.asList(s), 60_000_000_000L, 200).size() == 12;
        assert LuaTiming.reportLines(java.util.Arrays.asList(s), 60_000_000_000L, 3).size() == 3;
    }

    // end-to-end LuaTiming stack: eventEnter/Exit, callEnter/Exit (skipped + nested), slowFrame, and 60s window report via injectable clock/sink
    static void timingEndToEndStackSlowFrameAndReport() {
        Thread savedMain = FrameClock.mainThread;
        long savedFrame = FrameClock.frameNo;
        double savedInterval = FrameClock.intervalMs;
        boolean savedOn = LuaTiming.guard.on;
        boolean savedLog = Settings.frameLog;
        int savedLevel = Telemetry.level;
        try {
            FrameClock.mainThread = Thread.currentThread();
            FrameClock.frameNo = 100;
            FrameClock.intervalMs = 16.0;
            Settings.frameLog = false;
            Telemetry.level = 0;
            LuaTiming.resetForTest();
            LuaTiming.guard.on = true;
            long[] ns = {1_000_000_000L};
            long[] ms = {10_000L};
            java.util.List<String> out = new java.util.ArrayList<>();
            LuaTiming.clock = () -> ns[0];
            LuaTiming.wallClock = () -> ms[0];
            LuaTiming.out = out::add;

            se.krka.kahlua.vm.LuaClosure fast = closure("media/lua/client/Fast.lua", 10);
            se.krka.kahlua.vm.LuaClosure slow = closure("media/lua/client/Slow.lua", 42);
            zombie.Lua.Event ev = new zombie.Lua.Event("OnTick", 0);

            // Frame 100: event + outer slow call + nested fast call + skipped call
            LuaTiming.eventEnter(ev);
            LuaTiming.callEnter(slow, false);
            ns[0] += 5_000_000L;
            LuaTiming.callEnter(fast, false);
            ns[0] += 2_000_000L;
            LuaTiming.callExit();
            LuaTiming.callEnter(fast, true);   // skipped: must not record a call
            ns[0] += 1_000_000L;
            LuaTiming.callExit();
            ns[0] += 5_000_000L;
            LuaTiming.callExit();              // window starts here (depth 0)
            LuaTiming.eventExit();
            assert out.isEmpty() : out;

            // Advance to frame 101 with a slow 80 ms previous interval: triggers slowFrame on first Lua activity
            FrameClock.frameNo = 101;
            FrameClock.intervalMs = 80.0;
            ms[0] += 2_000L;
            LuaTiming.eventEnter(ev);
            assert out.size() == 1 && out.get(0).contains("lua slow frame 80 ms:") && out.get(0).contains("Slow.lua:42 13.0 ms;") : out;

            // Advance past the 60 s window and exit depth 0: emits minute report ordered slowest first, clears stats
            ns[0] += 60_000_000_000L;
            LuaTiming.callEnter(fast, false);
            ns[0] += 4_000_000L;
            LuaTiming.callExit();
            LuaTiming.eventExit();
            assert out.size() == 3 : out;
            assert out.get(1).contains("OnTick") && out.get(1).contains("1 calls") && out.get(1).contains("Slow.lua:42") : out;
            assert out.get(2).contains("OnTick") && out.get(2).contains("2 calls") && out.get(2).contains("Fast.lua:10") : out;
            assert LuaTiming.statForTest(slow).calls == 0;   // stats cleared after report
        } finally {
            LuaTiming.resetForTest();
            LuaTiming.guard.on = savedOn;
            Settings.frameLog = savedLog;
            Telemetry.level = savedLevel;
            FrameClock.mainThread = savedMain;
            FrameClock.frameNo = savedFrame;
            FrameClock.intervalMs = savedInterval;
        }
    }

    private static se.krka.kahlua.vm.LuaClosure closure(String file, int line) {
        Prototype p = new Prototype();
        Protos.name(p, file, file, null);
        p.lines = new int[] {line};
        return new se.krka.kahlua.vm.LuaClosure(p, null);
    }

    // a window's self time excludes its children; children count only inside their window
    static void uiTimingSelfExcludesChildren() {
        long[] t = {0};
        UiTiming.clock = () -> t[0];
        UiTiming.resetForTest();
        Object win = new Object(), child = new Object();
        UiTiming.elementEnterNamed(win, "W", 100);
        t[0] = 10; UiTiming.elementEnterNamed(child, "C", 104);
        t[0] = 30; UiTiming.elementExit(110);
        t[0] = 50; UiTiming.elementExit(120);
        UiTiming.Stat s = UiTiming.statForTest("W");
        assert s.inclNs == 50 && s.selfNs == 30 && s.renders == 1 && s.draws == 20 : s.inclNs + " " + s.selfNs;
        assert UiTiming.statForTest("C") == null;
        UiTiming.Stat c = UiTiming.partForTest("C");
        assert c.selfNs == 20 && c.renders == 1 && c.draws == 6 && UiTiming.partForTest("W") == null;
        var lines = UiTiming.partLines(java.util.List.of(c), 1_000_000_000L);
        assert lines.size() == 1 && lines.get(0).contains("ui part:") && lines.get(0).endsWith("C") : lines;
    }

    // an exception unwinding through render runs the exit advice; the stack is balanced afterwards
    static void uiTimingBalancedAfterThrow() {
        UiTiming.resetForTest();
        UiTiming.elementEnterNamed(new Object(), "W", 0);
        UiTiming.elementEnterNamed(new Object(), "C", 0);
        UiTiming.elementExit(0);   // onThrowable exit of the child
        UiTiming.elementExit(0);   // onThrowable exit of the window
        UiTiming.elementExit(0);   // one exit too many: ignored
        assert UiTiming.depthForTest() == 0;
    }

    static void uiTimingDeepNesting() {
        UiTiming.resetForTest();
        for (int i = 0; i < 100; i++) UiTiming.elementEnterNamed(new Object(), i == 0 ? "W" : "C" + i, 0);
        for (int i = 0; i < 100; i++) UiTiming.elementExit(0);
        assert UiTiming.depthForTest() == 0 && UiTiming.statForTest("W").renders == 1;
    }

    static void uiTimingDrawsNeverNegative() {
        UiTiming.resetForTest();
        UiTiming.elementEnterNamed(new Object(), "W", 500);
        UiTiming.elementExit(3);   // the state was swapped mid-render
        assert UiTiming.statForTest("W").draws == 0;
        UiTiming.elementEnterNamed(new Object(), "W", -1);   // unreadable
        UiTiming.elementExit(40);
        assert UiTiming.statForTest("W").draws == 0 && UiTiming.statForTest("W").renders == 2;
    }

    static void uiTimingGroupsByName() {
        UiTiming.resetForTest();
        for (int i = 0; i < 3; i++) { UiTiming.elementEnterNamed(new Object(), "ISInventoryPage", 0); UiTiming.elementExit(0); }
        assert UiTiming.statForTest("ISInventoryPage").renders == 3;
    }

    static void uiTimingNameWithoutLuaTable() {
        assert UiTiming.windowName("ISInventoryPage", "UIElement", "media/lua/client/ISUI/ISInventoryPage.lua")
            .equals("ISInventoryPage (media/lua/client/ISUI/ISInventoryPage.lua)");
        assert UiTiming.windowName(null, "ActionProgressBar", null).equals("ActionProgressBar (java)");
    }

    static void uiTimingReport() {
        java.util.List<UiTiming.Stat> all = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) { UiTiming.Stat s = new UiTiming.Stat("w" + i); s.inclNs = i * 1_000_000L; s.selfNs = s.inclNs / 2; s.renders = 60; s.draws = 600; all.add(s); }
        java.util.List<String> l = UiTiming.reportLines(all, 1_000_000_000L, 5_000_000L, 120);
        assert l.size() == 17 && l.get(0).startsWith("[PZButter] ui: total") && l.get(0).contains("5.000 ms/s") && l.get(0).contains("0.042 ms/frame");
        assert l.get(2).contains("w19") && l.get(2).contains("19.000 ms/s") && l.get(2).contains("10 draws/render");
    }

    // the time no window line covers: the total minus every window, floored at zero
    static void uiTimingReportRest() {
        UiTiming.Stat a = new UiTiming.Stat("a"), b = new UiTiming.Stat("b");
        a.inclNs = 10_000_000L; b.inclNs = 20_000_000L;
        java.util.List<UiTiming.Stat> all = java.util.Arrays.asList(a, b);
        java.util.List<String> l = UiTiming.reportLines(all, 1_000_000_000L, 50_000_000L, 10);
        assert l.get(1).contains("rest") && l.get(1).contains("20.000 ms/s") : l.get(1);
        l = UiTiming.reportLines(all, 1_000_000_000L, 25_000_000L, 10);
        assert l.get(1).contains("rest") && l.get(1).contains("0.000 ms/s") : l.get(1);
    }

    // the menu and loading frames before the first window are not in the first report
    static void uiTimingFirstWindowStartsClean() {
        long[] t = {0};
        UiTiming.clock = () -> t[0];
        UiTiming.resetForTest();
        for (int i = 0; i < 3; i++) { UiTiming.uiEnter(); t[0] += 5_000_000; UiTiming.uiExit(); }
        assert UiTiming.uiNsForTest() == 15_000_000 && UiTiming.framesForTest() == 3;
        UiTiming.elementEnterNamed(new Object(), "W", 0);
        t[0] += 1_000_000;
        UiTiming.elementExit(0);
        assert UiTiming.uiNsForTest() == 0 && UiTiming.framesForTest() == 0;
    }

    // a window is named after the file that defines it; the base UI files it derives from are passed over
    static void uiTimingPickFile() {
        String base = "media/lua/client/ISUI/ISUIElement.lua", base2 = "media/lua/client/ISUI/ISPanel.lua";
        assert UiTiming.pickFile(base, "mods/x/media/lua/client/MyWin.lua").endsWith("MyWin.lua");
        assert UiTiming.pickFile(base, base2).equals(base);
        assert UiTiming.pickFile(null, null) == null;
        assert UiTiming.pickFile(null, "a/MyWin.lua").endsWith("MyWin.lua");
    }

    static void uiTimingOffByDefault() {
        SelfTest.load("enabled=true\n");
        UiTiming.guard.arm();
        assert !UiTiming.guard.on;
    }

    // ---- translatorPlainText: a %-free translation with no arguments skips the formatter ----

    static void translatorPlainText() throws Exception {
        SelfTest.load("enabled=true\n");
        UiPatches.plainGuard.arm();
        assert !UiPatches.plainGuard.on : "translatorPlainText defaults off";

        SelfTest.load("enabled=true\ntranslatorPlainText=true\n");
        UiPatches.plainGuard.arm();
        assert UiPatches.plainGuard.on : "template turns the guard on";

        assert UiPatches.plain("no percent here", new Object[0]) : "no percent and no args: as it is";
        assert !UiPatches.plain("hi %s", new Object[0]) : "a percent goes through the formatter";
        assert !UiPatches.plain(null, new Object[0]) : "no text, no fast path";
        assert !UiPatches.plain("plain", null) : "no args array, no fast path";
        assert !UiPatches.plain("plain", new Object[] {"a"}) : "an argument goes through the formatter";

        // "the same characters out": for a %-free string the formatter itself changes nothing
        assert "no percent here".formatted(new Object[0]).equals("no percent here") : "formatter is the identity here";

        SelfTest.load("enabled=true\n");
        UiPatches.plainGuard.arm();
        assert !UiPatches.plainGuard.on : "defaults restored";
    }

    // ---- uiElementUpdateSkip: update() returns early for an invisible element with no children ----

    static void uiElementUpdateSkip() throws Exception {
        SelfTest.load("enabled=true\n");
        UiPatches.skipGuard.arm();
        assert !UiPatches.skipGuard.on : "uiElementUpdateSkip defaults off";

        SelfTest.load("enabled=true\nuiElementUpdateSkip=true\n");
        UiPatches.skipGuard.arm();
        assert UiPatches.skipGuard.on : "template turns the guard on";

        zombie.ui.UIElement e = new zombie.ui.UIElement();
        assert UiPatches.skipElementUpdate(e) == false : "a visible element keeps updating";
        e.visible = false;
        assert UiPatches.skipElementUpdate(e) : "invisible and childless: skip";
        zombie.ui.UIElement child = new zombie.ui.UIElement();
        e.AddChild(child);
        assert UiPatches.skipElementUpdate(e) == false : "children keep their updates";
        e.RemoveChild(child);
        assert UiPatches.skipElementUpdate(e) : "childless again";

        SelfTest.load("enabled=true\n");
        UiPatches.skipGuard.arm();
        assert !UiPatches.skipGuard.on : "defaults restored";
    }
}