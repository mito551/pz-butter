package pzbutter;

import java.util.HashMap;
import java.util.Set;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.j2se.KahluaTableImpl;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;

/** C8 luaTickScan: handler shapes compiled with the game's Kahlua compiler. */
final class LuaTickScanTest {
    private LuaTickScanTest() {}

    private static final Set<String> ALL = Set.of("input", "screen", "ui", "move", "ticks");
    private static final KahluaTableImpl ENV = new KahluaTableImpl(new HashMap<>());
    private static final KahluaThread KT = new KahluaThread(J2SEPlatform.getInstance(), ENV);

    static void run() {
        KT.debugOwnerThread = Thread.currentThread();
        scanInputPinned();
        scanScreenPinned();
        scanUiPinned();
        scanMovePinned();
        scanTicksModuloPinned();
        scanPlainNotPinned();
        scanKindsSelect();
        scanFollowsCalledFunctions();
        scanDepthLimit();
        scanThrowPinned();
        scanPinsHandlerEveryFrame();
        scanFileLocalHelpers();
        scanVerdictFollowsFunction();
    }

    static void scanFileLocalHelpers() {
        try {
            ENV.rawset("isKeyDown", (se.krka.kahlua.vm.JavaFunction) (cf, n) -> 0);
            Object[] r = KT.pcall(compile("local function h() isKeyDown(1) end return function() h() end"), new Object[0]);
            assert LuaTickScan.scan((LuaClosure) r[1], ALL) != null : "a file-local helper is followed through the upvalue";
            r = KT.pcall(compile("local k = isKeyDown return function() k(1) end"), new Object[0]);
            assert LuaTickScan.scan((LuaClosure) r[1], ALL) != null : "an alias of a sensitive global is found";
            r = KT.pcall(compile("local a = 5 return function() return a end"), new Object[0]);
            assert LuaTickScan.scan((LuaClosure) r[1], ALL) == null;
        } finally { ENV.rawset("isKeyDown", null); }
    }

    /** The verdict belongs to the function: when an earlier handler leaves the list, the input handler that moved up is still pinned. */
    static void scanVerdictFollowsFunction() {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        LuaTick.setFpsForTest(240);
        LuaTick.setScan(true, ALL);
        var ev = new LuaTickTest.Ev("OnTick");
        var plain = compile("local a = 1");
        var input = compile("isKeyDown(1)");
        long skipped = 0;
        for (int f = 0; f < 60; f++) {
            LuaTick.eventEnter(ev);
            Object[] list = f < 10 ? new Object[] {plain, input} : new Object[] {input};   // the plain handler is removed at frame 10
            for (int h = 0; h < list.length; h++) {
                boolean skip = LuaTick.callEnter(list[h], false);
                LuaTick.callExit();
                if (f == 0) LuaTick.ran(0, h, 1_000_000);
                if (f >= 10 && skip) skipped++;
            }
            LuaTick.eventExit();
            LuaTick.frameEnd((f + 1) * 4_166_667L);
        }
        assert skipped == 0 : "the moved input handler was spaced out " + skipped + " times";
        LuaTick.configure(0, Set.of(), 8, 0);
    }

    private static LuaClosure compile(String src) {
        try { return LuaCompiler.loadstring(src, "t", ENV); } catch (java.io.IOException e) { throw new RuntimeException(e); }
    }

    private static void define(String src) {
        Object[] r = KT.pcall(compile(src), new Object[0]);
        assert Boolean.TRUE.equals(r[0]) : java.util.Arrays.toString(r);
    }

    private static String scan(String src) { return LuaTickScan.scan(compile(src), ALL); }

    static void scanInputPinned() { assert "input isKeyDown".equals(scan("return function() if isKeyDown(1) then end end")) : scan("return function() if isKeyDown(1) then end end"); }

    static void scanScreenPinned() { assert "screen getCameraOffX".equals(scan("return function() local x = getCameraOffX() end")); }

    static void scanUiPinned() { assert "ui drawText".equals(scan("return function(w) w:drawText('a') end")); }

    static void scanMovePinned() { assert "move setDir".equals(scan("return function(p) p:setDir(1) end")); }

    static void scanTicksModuloPinned() {
        assert "ticks modulo".equals(scan("return function(ticks) if ticks % 4 == 0 then end end"));
        assert scan("local n = 7 % 4 return function(ticks) return n end") == null : "a modulo of something else is not a throttle";
    }

    static void scanPlainNotPinned() {
        assert scan("return function(a) local t = {} t.x = a + 1 return t end") == null;
    }

    static void scanKindsSelect() {
        assert LuaTickScan.scan(compile("return function() isKeyDown(1) end"), Set.of("move")) == null : "a kind that is off is not looked for";
        assert LuaTickScan.scan(compile("return function(t) return t % 2 end"), Set.of("input")) == null;
    }

    static void scanFollowsCalledFunctions() {
        define("function pzbScanHelper() return getMouseX() end  PzbScanLib = {} function PzbScanLib.go() return Keyboard end");
        assert "input getMouseX".equals(scan("return function() pzbScanHelper() end")) : "a called global function is followed";
        assert scan("return function() PzbScanLib.go() end") != null : "Table.method(): the field is followed";
    }

    static void scanDepthLimit() {
        // pzbChain1 calls pzbChain2 ... the last one reads input
        for (int n : new int[] {3, 12}) {
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i <= n; i++) sb.append("function pzbChain").append(n).append('_').append(i).append("() ").append(i < n ? "pzbChain" + n + "_" + (i + 1) + "()" : "isKeyDown(1)").append(" end ");
            define(sb.toString());
            String r = scan("return function() pzbChain" + n + "_1() end");
            if (n == 3) assert r != null : "a chain of 3 is within depth 6";
            else assert r == null : "a chain of 12 is past depth 6 and not followed: " + r;
        }
    }

    static void scanThrowPinned() {
        String r = LuaTickScan.scan(new LuaClosure(new Prototype(), ENV), ALL);
        assert r != null && r.startsWith("scan failed") : r;
    }

    /** The dispatcher pins a handler the scan flags: it runs every frame although it is measured expensive. */
    static void scanPinsHandlerEveryFrame() {
        long skipped = skips("isKeyDown(1)", true), plain = skips("local a = 1", true), off = skips("isKeyDown(1)", false);
        assert skipped == 0 : "the scanned handler is never spaced out: " + skipped;
        assert plain > 0 && off > 0 : "a plain handler, and any handler with the scan off, is spaced: " + plain + " " + off;
        LuaTick.configure(0, Set.of(), 8, 0);
    }

    private static long skips(String src, boolean scanOn) {
        LuaTick.configure(60, Set.of("OnTick"), 8, 20_000);
        LuaTick.setFpsForTest(240);
        LuaTick.setScan(scanOn, ALL);
        var ev = new LuaTickTest.Ev("OnTick");
        var fn = compile(src);
        long skipped = 0;
        for (int f = 0; f < 60; f++) {
            LuaTick.eventEnter(ev);
            boolean skip = LuaTick.callEnter(fn, false);
            LuaTick.callExit();
            LuaTick.eventExit();
            if (f == 0) LuaTick.ran(0, 0, 1_000_000);   // measured expensive
            else if (skip) skipped++;
            LuaTick.frameEnd((f + 1) * 4_166_667L);
        }
        return skipped;
    }
}
