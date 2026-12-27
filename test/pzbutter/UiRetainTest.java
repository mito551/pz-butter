package pzbutter;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.concurrent.CompletableFuture;

import zombie.core.Styles.AlphaOp;
import zombie.core.Styles.GeometryData;
import zombie.core.Styles.Style;
import zombie.core.profiling.PerformanceProfileProbe;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;

/** Plan 3c checks (uiCensus first). Run from SelfTest.main; failures are AssertionErrors. */
final class UiRetainTest {
    private UiRetainTest() {}

    static void run() {
        censusKinds();
        censusMixEqualValues();
        censusStableFraction();
        censusMouseAnswerNeedsRect();
        censusVolatileCallNotStable();
        censusChildFoldsIntoWindow();
        censusStableSameElement();
        censusReportLines();
        censusNeedsUiTiming();
        censusChildStableInsideVolatileWindow();
        censusReusableNotDoubleCounted();
        censusChildVolatileNotReusable();
        censusExitMismatchUnwinds();
        censusReusableSumsStableChildren();
        censusReusableThreeLevels();
        censusReusableMixedThreeLevels();
        censusChildReportLine();
        sliceCopyIsComplete();
        sliceCopyDoesNotAliasVars();
        sliceReplayableTypes();
        sliceRejectsUnreadyTexture();
        sliceShiftToleratesRoundedText();
        sliceRejectsDrawerFutureProbe();
        sliceRecordReplayRoundTrip();
        sliceRecordReusesEntries();
        readSameSemantics();
        readSetStillSame();
        readSetIdenticalWithIndex();
        indexBuiltAt4();
        nonPlainKeysLinear();
        retainNeedsSameStencil();
        retainRejectsSliceOnError();
        retainVolatileNeverReplays();
        retainNeedsSameEpochFboGeometryReads();
        retainGeometryOfElement();
        try { retainNotesFillOpenRecord(); } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        retainSuspendedNotesNothing();
        try { retainMouseNeedsSamePosition(); retainUnverifiableAnswerIsVolatile(); retainAnswerClonesNestedArrays(); retainDeepNestingKeepsNothing(); } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        retainJavaRenderOverrideIsLive();
        retainRenderWriteIsVolatile();
        retainVoidCallBetweenFramesDropsPicture();
        retainBalanceOnErrorAndThrow();
        retainReplayThrowLeavesNothingOpen();
        retainExcludeAndModsFilter();
        retainSettingsAndInit();
        retainControlsSnapshot();
        segmentsReplayOrder();
        retainOverrideChildKeepsParentLive();
        retainPrunesStaleRecords();
        infoPrunesStaleEntries();
        retainChildrenReplayBalanced();
        retainChildrenUnobservedControlIsLive();
        retainChildrenUnbalancedStencilIsLive();
        retainChildrenSetting();
        cheapChildDecision();
        cheapChildRendersFresh();
        motionStartsOnChange();
        motionEndsOnIdentical();
        motionNeedsRecord();
        motionExpires100ms();
        grantWithinRoom();
        deniedFloorRendersAtStockRate();
        inputNotGated();
        noCapNoGating();
        emaBudgetCapped();
        emaBudgetUncapped();
        emaNoSampleZero();
        emaWeightEighth();
        emaExcludesFresh();
        learnInvarianceExact();
        mismatchClears();
        moveReplayChildren();
        childNeverQualifies();
        shiftAppliesToBoundsAndHash();
    }

    static void censusKinds() {
        assert UiCensus.kind("getTimestampMs") == UiCensus.TIME && UiCensus.kind("getMillisSinceLastRender") == UiCensus.TIME;
        assert UiCensus.kind("getMouseX") == UiCensus.MOUSE && UiCensus.kind("ZombRand") == UiCensus.RANDOM;
        assert UiCensus.kind("getWidth") == UiCensus.OTHER;
    }

    static void censusMixEqualValues() {
        long a = UiCensus.mix(UiCensus.mix(1, "x", Double.valueOf(3.0)), "s", new String("hp"));
        long b = UiCensus.mix(UiCensus.mix(1, "x", Double.valueOf(3.0)), "s", new String("hp"));
        assert a == b;
        assert a != UiCensus.mix(UiCensus.mix(1, "x", Double.valueOf(4.0)), "s", "hp");
        Object o1 = new Object(), o2 = new Object();
        assert UiCensus.mix(1, "o", o1) != UiCensus.mix(1, "o", o2);   // identity for objects
    }

    static void censusStableFraction() {
        UiCensus.resetForTest();
        UiCensus.renderDone("W (w.lua)", 42, false, 10, 2);
        UiCensus.renderDone("W (w.lua)", 42, false, 10, 2);   // stable
        UiCensus.renderDone("W (w.lua)", 43, false, 10, 2);
        UiCensus.renderDone("W (w.lua)", 43, true, 10, 2);    // volatile: not stable
        assert UiCensus.statForTest("W (w.lua)").stable == 1 && UiCensus.statForTest("W (w.lua)").renders == 4;
    }

    // a mouse answer is hashed only inside the element's rectangle; an Object has none, so it never counts
    static void censusMouseAnswerNeedsRect() {
        UiCensus.resetForTest();
        Object el = new Object();
        UiCensus.elementEnterNamed(el, "W");
        UiCensus.noteCall("getMouseX");
        UiCensus.noteRead("getMouseX", 5.0);
        UiCensus.callExit();
        UiCensus.noteCall("getWidth");
        UiCensus.noteRead("getWidth", 3.0);
        UiCensus.callExit();
        UiCensus.elementExit(el);
        UiCensus.Stat s = UiCensus.statForTest("W");
        assert s.reads == 1 && s.byKind[UiCensus.MOUSE] == 1 && s.byKind[UiCensus.OTHER] == 1;
    }

    // a clock read makes every render volatile, so even identical renders are never stable
    static void censusVolatileCallNotStable() {
        UiCensus.resetForTest();
        Object el = new Object();
        for (int i = 0; i < 2; i++) {
            UiCensus.elementEnterNamed(el, "W");
            UiCensus.noteCall("getTimestampMs");
            UiCensus.callExit();
            UiCensus.elementExit(el);
        }
        UiCensus.Stat s = UiCensus.statForTest("W");
        assert s.renders == 2 && s.stable == 0 && s.volatileRenders == 2;
    }

    // a child's reads and volatility belong to the window's render; the child's entry counts as an entry of the window
    static void censusChildFoldsIntoWindow() {
        UiCensus.resetForTest();
        Object win = new Object(), child = new Object();
        UiCensus.elementEnterNamed(win, "W");
        UiCensus.noteRead("k", 1.0);
        UiCensus.elementEnterNamed(child, null);
        UiCensus.noteVolatile();
        UiCensus.elementExit(child);
        UiCensus.elementExit(win);
        UiCensus.Stat s = UiCensus.statForTest("W");
        assert s.renders == 1 && s.entries == 2 && s.volatileRenders == 1 && s.reads == 1;
    }

    // the same element, the same reads: the second render is stable, a different read is not
    static void censusStableSameElement() {
        UiCensus.resetForTest();
        Object el = new Object();
        for (int i = 0; i < 3; i++) {
            UiCensus.elementEnterNamed(el, "W");
            UiCensus.noteRead("k", 1.0);
            UiCensus.elementExit(el);
        }
        assert UiCensus.statForTest("W").renders == 3 && UiCensus.statForTest("W").stable == 2;
    }

    static void censusReportLines() {
        UiCensus.Stat s = new UiCensus.Stat("W");
        s.renders = 2;
        s.stable = 1;
        s.reads = 6;
        UiTiming.Stat t = new UiTiming.Stat("W");
        t.inclNs = 10_000_000L;
        Map<String, UiTiming.Stat> timing = new HashMap<>();
        timing.put("W", t);
        Map<String, UiCensus.Stat> census = new HashMap<>();
        census.put("W", s);
        List<String> l = UiCensus.reportLines(census, new HashMap<>(), timing, 1_000_000_000L);
        assert l.size() == 1;
        assert l.get(0).contains("10.000 ms/s") && l.get(0).contains("stable  50.0%") && l.get(0).contains("5.000 ms/s");
    }

    // uiCensus needs uiTiming: without it the census stays off (one log line)
    static void censusNeedsUiTiming() {
        SelfTest.load("enabled=true\nuiCensus=true\n");
        UiTiming.guard.on = false;
        UiCensus.init();
        assert !UiCensus.guard.on;
        SelfTest.load("enabled=true\nuiTiming=true\nuiCensus=true\n");
        UiTiming.guard.arm();
        UiCensus.init();
        assert UiCensus.guard.on;
        UiCensus.guard.on = false;
        UiTiming.guard.on = false;
    }

    // one render of window W with child C inside it: W runs winNs, C runs childNs (both on the driven clock)
    private static void renderWithChild(long[] t, Object win, Object child, boolean winVolatile, boolean childVolatile,
                                        long winNs, long childNs) {
        long start = t[0];
        UiCensus.elementEnterNamed(win, "W");
        UiCensus.noteRead("k", 1.0);
        if (winVolatile) UiCensus.noteVolatile();
        t[0] += 1_000_000L;
        UiCensus.elementEnterNamed(child, "C");
        UiCensus.noteRead("k", 2.0);
        if (childVolatile) UiCensus.noteVolatile();
        t[0] += childNs;
        UiCensus.elementExit(child);
        t[0] = start + winNs;
        UiCensus.elementExit(win);
    }

    // W reads the clock every render, so W is never stable; its child C is, from the second render on: 5 ms reusable
    static void censusChildStableInsideVolatileWindow() {
        UiCensus.resetForTest();
        long[] t = {0};
        UiTiming.clock = () -> t[0];
        Object win = new Object(), child = new Object();
        renderWithChild(t, win, child, true, false, 7_000_000L, 5_000_000L);
        UiCensus.Stat w = UiCensus.statForTest("W");
        assert w.reusableNs == 0 && w.stable == 0;   // first render: nothing kept yet
        renderWithChild(t, win, child, true, false, 7_000_000L, 5_000_000L);
        assert w.reusableNs == 5_000_000L && w.stable == 0;
        UiCensus.ChildStat c = UiCensus.childStatForTest("W > C");
        assert c.renders == 2 && c.stable == 1 && c.inclNs == 10_000_000L;
        UiTiming.clock = System::nanoTime;
    }

    // W and C both stable: W's reusable time is W's own inclusive time, C's is not added on top
    static void censusReusableNotDoubleCounted() {
        UiCensus.resetForTest();
        long[] t = {0};
        UiTiming.clock = () -> t[0];
        Object win = new Object(), child = new Object();
        renderWithChild(t, win, child, false, false, 10_000_000L, 5_000_000L);
        renderWithChild(t, win, child, false, false, 10_000_000L, 5_000_000L);
        UiCensus.Stat w = UiCensus.statForTest("W");
        assert w.stable == 1 && w.reusableNs == 10_000_000L;
        assert UiCensus.childStatForTest("W > C").stable == 1;
        UiTiming.clock = System::nanoTime;
    }

    // C sees a volatile read: C is not reusable, and W (which contains it) gives nothing either
    static void censusChildVolatileNotReusable() {
        UiCensus.resetForTest();
        long[] t = {0};
        UiTiming.clock = () -> t[0];
        Object win = new Object(), child = new Object();
        renderWithChild(t, win, child, false, true, 10_000_000L, 5_000_000L);
        renderWithChild(t, win, child, false, true, 10_000_000L, 5_000_000L);
        assert UiCensus.statForTest("W").reusableNs == 0;
        assert UiCensus.childStatForTest("W > C").stable == 0;
        UiTiming.clock = System::nanoTime;
    }

    // an element that reads one value, is volatile when asked, runs inside() (children advance the clock), then takes ns
    private static void element(long[] t, Object el, String name, boolean volatileRead, long ns, Runnable inside) {
        long start = t[0];
        UiCensus.elementEnterNamed(el, name);
        UiCensus.noteRead("k", 1.0);
        if (volatileRead) UiCensus.noteVolatile();
        inside.run();
        t[0] = start + ns;
        UiCensus.elementExit(el);
    }

    // the window exits without its child's exit: the child is dropped, the window's own render is the last one
    static void censusExitMismatchUnwinds() {
        UiCensus.resetForTest();
        long[] t = {0};
        UiTiming.clock = () -> t[0];
        Object win = new Object(), child = new Object();
        UiCensus.elementExit(new Object());   // a stray exit with nothing open: nothing happens
        assert UiCensus.depthForTest() == 0;
        UiCensus.elementEnterNamed(win, "W");
        UiCensus.noteRead("k", 1.0);
        t[0] += 1_000_000L;
        UiCensus.elementEnterNamed(child, "C");
        UiCensus.noteRead("k", 2.0);
        t[0] += 5_000_000L;
        UiCensus.elementExit(win);   // the child's exit never came
        assert UiCensus.depthForTest() == 0;
        renderWithChild(t, win, child, false, false, 10_000_000L, 5_000_000L);
        renderWithChild(t, win, child, false, false, 10_000_000L, 5_000_000L);
        UiCensus.Stat w = UiCensus.statForTest("W");
        assert UiCensus.depthForTest() == 0;
        assert w.renders == 3 && w.reusableNs == 10_000_000L && w.reusableNs <= 2 * 10_000_000L;
        UiTiming.clock = System::nanoTime;
    }

    // unstable window, two stable panels of 3 and 4 ms: the window can reuse 7 ms
    static void censusReusableSumsStableChildren() {
        UiCensus.resetForTest();
        long[] t = {0};
        UiTiming.clock = () -> t[0];
        Object win = new Object(), c1 = new Object(), c2 = new Object();
        for (int i = 0; i < 2; i++) {
            element(t, win, "W", true, 10_000_000L, () -> {
                element(t, c1, "C1", false, 3_000_000L, () -> { });
                element(t, c2, "C2", false, 4_000_000L, () -> { });
            });
        }
        assert UiCensus.statForTest("W").reusableNs == 7_000_000L;
        UiTiming.clock = System::nanoTime;
    }

    // unstable W > stable P (6 ms) > stable G (2 ms): P is reusable whole, G is not added on top
    static void censusReusableThreeLevels() {
        UiCensus.resetForTest();
        long[] t = {0};
        UiTiming.clock = () -> t[0];
        Object win = new Object(), p = new Object(), g = new Object();
        for (int i = 0; i < 2; i++) {
            element(t, win, "W", true, 10_000_000L, () ->
                element(t, p, "P", false, 6_000_000L, () ->
                    element(t, g, "G", false, 2_000_000L, () -> { })));
        }
        assert UiCensus.statForTest("W").reusableNs == 6_000_000L;
        UiTiming.clock = System::nanoTime;
    }

    // unstable W > unstable P (volatile read in P) > stable G (2 ms): only G is reusable
    static void censusReusableMixedThreeLevels() {
        UiCensus.resetForTest();
        long[] t = {0};
        UiTiming.clock = () -> t[0];
        Object win = new Object(), p = new Object(), g = new Object();
        for (int i = 0; i < 2; i++) {
            element(t, win, "W", true, 10_000_000L, () ->
                element(t, p, "P", true, 6_000_000L, () ->
                    element(t, g, "G", false, 2_000_000L, () -> { })));
        }
        assert UiCensus.statForTest("W").reusableNs == 2_000_000L;
        UiTiming.clock = System::nanoTime;
    }

    // the report: one window line with a reusable column, one census child line in the brief's format
    static void censusChildReportLine() {
        UiCensus.resetForTest();
        long[] t = {0};
        UiTiming.clock = () -> t[0];
        Object win = new Object(), child = new Object();
        renderWithChild(t, win, child, true, false, 10_000_000L, 5_000_000L);
        renderWithChild(t, win, child, true, false, 10_000_000L, 5_000_000L);
        Map<String, UiTiming.Stat> timing = new HashMap<>();
        UiTiming.Stat ts = new UiTiming.Stat("W");
        ts.inclNs = 20_000_000L;
        timing.put("W", ts);
        List<String> lines = UiCensus.report(timing, 1_000_000_000L);
        List<String> children = new java.util.ArrayList<>();
        String window = null;
        for (String l : lines) {
            if (l.startsWith("[PZButter] census child:")) children.add(l);
            else if (l.startsWith("[PZButter] census:")) window = l;
        }
        assert window != null && window.contains("reusable");
        assert children.size() == 1;
        assert children.get(0).contains("ms/s  stable  50.0%  W > C");
        UiTiming.clock = System::nanoTime;
    }

    // a state whose first slots are objects (CheckSpriteSlots only fills the slot at numSprites)
    private static GenericSpriteRenderState state() {
        GenericSpriteRenderState s = new GenericSpriteRenderState(0) { };
        for (int i = 0; i < 8; i++) {
            s.numSprites = i;
            s.CheckSpriteSlots();
        }
        s.numSprites = 0;
        return s;
    }

    private static void put(GenericSpriteRenderState s, int i, TextureDraw.Type t, float x) {
        TextureDraw d = s.sprite[i];
        d.type = t;
        d.x0 = x;
        d.vars = new float[] {x};
        d.tex = null;
    }

    private static Style style(int id) {
        return new Style() {
            public void setupState() { }
            public void resetState() { }
            public int getStyleID() { return id; }
            public AlphaOp getAlphaOp() { return null; }
            public boolean getRenderSprite() { return true; }
            public GeometryData build() { return null; }
            public void render(int a, int b) { }
        };
    }

    // copy carries every instance field: set each to a distinct value by reflection, copy, compare
    static void sliceCopyIsComplete() {
        try { copyCarriesEveryField(); } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    private static void copyCarriesEveryField() throws ReflectiveOperationException {
        TextureDraw a = new TextureDraw(), b = new TextureDraw();
        b.drawer = new TextureDraw.GenericDrawer() { public void render() { } };
        b.future = CompletableFuture.completedFuture(null);
        b.probe = new PerformanceProfileProbe("copy-test");
        int i = 1;
        for (Field f : TextureDraw.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            String n = f.getName();
            // handles a kept slice never holds: copy leaves them null (ImDrawData needs native imgui, so it is never set)
            if (n.equals("drawer") || n.equals("future") || n.equals("probe") || n.equals("imDrawData")) continue;
            f.setAccessible(true);
            Class<?> t = f.getType();
            if (t == float.class) f.setFloat(a, i++);
            else if (t == int.class) f.setInt(a, i++);
            else if (t == boolean.class) f.setBoolean(a, true);
            else if (t == byte.class) f.setByte(a, (byte) i++);
            else if (t == TextureDraw.Type.class) f.set(a, TextureDraw.Type.glStencilFunc);
            else if (t == float[].class) f.set(a, new float[] {i++});
            else if (t == Texture.class) f.set(a, new Texture());
        }
        UiSlice.copy(a, b);
        assert b.drawer == null && b.future == null && b.probe == null && b.imDrawData == null;
        for (Field f : TextureDraw.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            Object x = f.get(a), y = f.get(b);
            assert java.util.Objects.equals(x, y) || (x instanceof float[] fa && Arrays.equals(fa, (float[]) y)) : f.getName();
        }
    }

    static void sliceCopyDoesNotAliasVars() {
        TextureDraw src = new TextureDraw(), dst = new TextureDraw();
        src.vars = new float[] {1f, 2f};
        UiSlice.copy(src, dst);
        assert dst.vars != src.vars && Arrays.equals(dst.vars, new float[] {1f, 2f});
        src.vars[0] = 9f;
        assert dst.vars[0] == 1f;
        float[] kept = dst.vars;
        UiSlice.copy(src, dst);   // same length: the destination keeps its own array
        assert dst.vars == kept;
        src.vars = new float[3];
        UiSlice.copy(src, dst);   // other length: a fresh array of the source's length
        assert dst.vars.length == 3 && dst.vars != src.vars;
        src.vars = null;
        UiSlice.copy(src, dst);
        assert dst.vars == null;
    }

    static void sliceReplayableTypes() {
        Set<TextureDraw.Type> want = EnumSet.of(TextureDraw.Type.glDraw, TextureDraw.Type.glStencilFunc,
                TextureDraw.Type.glStencilOp, TextureDraw.Type.glStencilMask, TextureDraw.Type.glColorMask,
                TextureDraw.Type.glAlphaFunc, TextureDraw.Type.glBlendFunc, TextureDraw.Type.glBlendFuncSeparate,
                TextureDraw.Type.glEnable, TextureDraw.Type.glDisable);
        for (TextureDraw.Type t : TextureDraw.Type.values()) assert UiSlice.replayable(t) == want.contains(t) : t;
    }

    // a texture still loading (EMPTY) makes the range unkept; no texture is fine. A READY Texture cannot be built
    // headless (its constructors reach GL), so the accept branch for a ready texture is not exercised here.
    static void sliceRejectsUnreadyTexture() {
        GenericSpriteRenderState s = state();
        put(s, 0, TextureDraw.Type.glDraw, 1f);
        s.sprite[0].tex = new Texture();
        assert UiSlice.record(s, 0, 1, null) == null;
        s.sprite[0].tex = null;
        assert UiSlice.record(s, 0, 1, null) != null;
    }

    // a dragged window: rounded text may land up to a pixel off, more is another picture
    static void sliceShiftToleratesRoundedText() {
        GenericSpriteRenderState s = state();
        put(s, 0, TextureDraw.Type.glDraw, 1f);
        put(s, 1, TextureDraw.Type.glEnable, 2f);
        UiSlice kept = UiSlice.record(s, 0, 2, null);
        TextureDraw d = s.sprite[0];
        float x0 = d.x0, x1 = d.x1, x2 = d.x2, x3 = d.x3;
        for (float off : new float[] {0f, 0.6f, 1.1f}) {
            d.x0 = x0 + 5 + off; d.x1 = x1 + 5 + off; d.x2 = x2 + 5 + off; d.x3 = x3 + 5 + off;
            long took = Work.counter("uiMoveSame").sum(), refused = Work.counter("uiMoveOffPlace").sum();
            boolean ok = off < 1;
            assert UiSlice.sameShifted(kept, s, 0, 2, 5, 0) == ok : off + " pixels off";
            assert Work.counter("uiMoveSame").sum() == took + (ok ? 1 : 0) && Work.counter("uiMoveOffPlace").sum() == refused + (ok ? 0 : 1) : "counted: " + off;
        }
        d.x0 = x0 + 5; d.x1 = x1 + 5; d.x2 = x2 + 5; d.x3 = x3 + 5;
        s.sprite[1].a++;   // something else differs as well: not refused for its place alone
        long refused = Work.counter("uiMoveOffPlace").sum();
        assert !UiSlice.sameShifted(kept, s, 0, 2, 9, 0) && Work.counter("uiMoveOffPlace").sum() == refused;
    }

    // record refuses any range holding a non-null drawer, future, probe, or a non-replayable entry
    static void sliceRejectsDrawerFutureProbe() {
        GenericSpriteRenderState s = state();
        put(s, 0, TextureDraw.Type.glDraw, 1f);
        put(s, 1, TextureDraw.Type.glEnable, 2f);
        assert UiSlice.record(s, 0, 2, null) != null;
        s.sprite[0].drawer = new TextureDraw.GenericDrawer() { public void render() { } };
        assert UiSlice.record(s, 0, 2, null) == null;
        s.sprite[0].drawer = null;
        s.sprite[0].future = CompletableFuture.completedFuture(null);
        assert UiSlice.record(s, 0, 2, null) == null;
        s.sprite[0].future = null;
        s.sprite[0].probe = new PerformanceProfileProbe("reject-test");
        assert UiSlice.record(s, 0, 2, null) == null;
        s.sprite[0].probe = null;
        assert UiSlice.record(s, 0, 2, null) != null;
        put(s, 1, TextureDraw.Type.DrawModel, 2f);
        assert UiSlice.record(s, 0, 2, null) == null;
    }

    // record copies a range, replay writes it into another state's own slots, and the kept slice aliases nothing
    static void sliceRecordReplayRoundTrip() {
        GenericSpriteRenderState src = state();
        put(src, 0, TextureDraw.Type.glEnable, 0f);   // outside the recorded range
        put(src, 1, TextureDraw.Type.glDraw, 1f);
        src.sprite[1].flipped = true;
        src.sprite[1].col0 = 7;
        src.style[1] = style(11);
        put(src, 2, TextureDraw.Type.glStencilFunc, 2f);
        put(src, 3, TextureDraw.Type.glDraw, 3f);
        src.style[3] = style(13);
        UiSlice sl = UiSlice.record(src, 1, 4, null);
        assert sl != null && sl.n == 3;
        assert sl.styles[0] == src.style[1] && sl.styles[2] == src.style[3];
        assert sl.entries[0] != src.sprite[1];   // the slice owns its entries

        GenericSpriteRenderState dst = state();
        UiSlice.replay(sl, dst);
        assert dst.numSprites == 3 && UiSlice.sameAs(sl, dst, 0, 3);
        assert UiSlice.sameAs(sl, src, 1, 4);
        for (int i = 0; i < 3; i++) assert dst.sprite[i] != sl.entries[i];   // the state's own slots
        dst.sprite[0].vars[0] = 99f;
        assert sl.entries[0].vars[0] == 1f;
        UiSlice.replay(sl, dst);   // replay appends
        assert dst.numSprites == 6 && UiSlice.sameAs(sl, dst, 3, 6);
    }

    // a second record into the same slice reuses its entries, and sameAs sees a changed field
    static void sliceRecordReusesEntries() {
        GenericSpriteRenderState s = state();
        put(s, 0, TextureDraw.Type.glDraw, 1f);
        put(s, 1, TextureDraw.Type.glDraw, 2f);
        UiSlice sl = UiSlice.record(s, 0, 2, null);
        TextureDraw first = sl.entries[0];
        put(s, 0, TextureDraw.Type.glDraw, 5f);
        assert UiSlice.record(s, 0, 2, sl) == sl;
        assert sl.entries[0] == first && first.x0 == 5f;
        assert UiSlice.sameAs(sl, s, 0, 2);
        assert !UiSlice.sameAs(sl, s, 0, 1);
        s.sprite[1].y2 = 9f;
        assert !UiSlice.sameAs(sl, s, 0, 2);
    }

    // ---- uiRetained: read sets, verify, replay decision ----

    static void readSameSemantics() {
        assert UiRetain.same(Double.valueOf(3.0), Double.valueOf(3.0));
        assert UiRetain.same("a", new String("a"));
        assert !UiRetain.same(new Object(), new Object());
        assert UiRetain.same(null, null);
        assert !UiRetain.same(1.0, 1.0f);
        assert !UiRetain.same(null, "a") && !UiRetain.same("a", null);
        Object o = new Object();
        assert UiRetain.same(o, o);
        assert UiRetain.same(Integer.valueOf(1000), Integer.valueOf(1000)) && UiRetain.same(Boolean.TRUE, Boolean.TRUE);
        assert !UiRetain.same(Double.valueOf(3.0), "3.0");
    }

    private static BiFunction<Object, Object, Object> reader(Map<Object, Map<Object, Object>> m) {
        return (t, k) -> m.get(t).get(k);
    }

    static void readSetStillSame() {
        Object t1 = new Object(), t2 = new Object();
        Map<Object, Map<Object, Object>> m = new HashMap<>();
        m.put(t1, new HashMap<>(Map.of("a", 1.0, "b", "x")));
        m.put(t2, new HashMap<>(Map.of("c", true)));
        UiRetain.ReadSet rs = new UiRetain.ReadSet();
        rs.add(t1, "a", 1.0);
        rs.add(t1, "b", "x");
        rs.add(t2, "c", true);
        assert rs.size() == 3 && rs.stillSame(reader(m));
        m.get(t1).put("a", 2.0);
        assert !rs.stillSame(reader(m));
        m.get(t1).put("a", 1.0);
        assert rs.stillSame(reader(m));
        m.get(t2).remove("c");   // a key removed: the reader answers null
        assert !rs.stillSame(reader(m));
        rs.clear();
        assert rs.size() == 0 && rs.stillSame(reader(m));
        for (int i = 0; i < 1000; i++) rs.add(t1, "a", 1.0);   // grows
        assert rs.size() == 1000;
    }

    private static void dump(UiRetain.ReadSet rs, java.util.List<Object> out) {
        for (int i = 0; i < rs.size(); i++) { out.add(rs.tableAt(i)); out.add(rs.keyAt(i)); out.add(rs.valueAt(i)); }
    }

    /** Random key streams over a few tables: the kept entries are the same with the index and with the linear scan only. */
    static void readSetIdenticalWithIndex() {
        java.util.Random rnd = new java.util.Random(31);
        Object[] tables = {new Object(), new Object(), new Object()};
        Object[] pool = new Object[60];
        for (int i = 0; i < pool.length; i++) {
            pool[i] = switch (i % 6) { case 0 -> "k" + i; case 1 -> (double) i; case 2 -> i % 2 == 0; case 3 -> (Object) Integer.valueOf(i); case 4 -> new Object(); default -> "k" + (i - 5); };
        }
        for (int round = 0; round < 50; round++) {
            UiRetain.ReadSet idx = new UiRetain.ReadSet(true, UiRetain.ReadSet.INDEX_AT);
            UiRetain.ReadSet lin = new UiRetain.ReadSet(true, Integer.MAX_VALUE);
            for (int i = 0; i < 400; i++) {
                Object t = tables[rnd.nextInt(tables.length)], k = pool[rnd.nextInt(pool.length)];
                Object v = rnd.nextInt(5);
                idx.add(t, k, v);
                lin.add(t, k, v);
            }
            java.util.List<Object> a = new java.util.ArrayList<>(), b = new java.util.ArrayList<>();
            dump(idx, a);
            dump(lin, b);
            assert a.equals(b) : "round " + round;
            assert idx.size() < 400 && idx.size() == lin.size();
            idx.clear();
            assert idx.size() == 0 && !idx.indexed(tables[0]);
        }
        // equal keys of different instances are one key; a key's first value stays
        Object t = new Object();
        UiRetain.ReadSet rs = new UiRetain.ReadSet(true, UiRetain.ReadSet.INDEX_AT);
        for (int i = 0; i < 10; i++) rs.add(t, "f" + i, i);
        rs.add(t, new String("f3"), 99);
        assert rs.size() == 10 && rs.valueAt(3).equals(3);
        // without the key every read is kept
        UiRetain.ReadSet off = new UiRetain.ReadSet(false, UiRetain.ReadSet.INDEX_AT);
        off.add(t, "a", 1);
        off.add(t, "a", 1);
        assert off.size() == 2;
    }

    static void indexBuiltAt4() {
        Object t = new Object();
        UiRetain.ReadSet rs = new UiRetain.ReadSet(true, UiRetain.ReadSet.INDEX_AT);
        for (int i = 0; i < 3; i++) rs.add(t, "k" + i, i);
        assert !rs.indexed(t);
        rs.add(t, "k3", 3);
        assert rs.indexed(t);
        for (int i = 4; i < 200; i++) rs.add(t, "k" + i, i);   // grows past the first table size
        assert rs.indexed(t) && rs.size() == 200;
        for (int i = 0; i < 200; i++) rs.add(t, "k" + i, -1);
        assert rs.size() == 200 && rs.valueAt(150).equals(150);
        rs.clear();
        rs.add(t, "z", 1);
        assert !rs.indexed(t) && rs.size() == 1;   // the emptied slot starts linear again
    }

    static void nonPlainKeysLinear() {
        Object t = new Object(), a = new Object(), b = new Object();
        UiRetain.ReadSet rs = new UiRetain.ReadSet(true, UiRetain.ReadSet.INDEX_AT);
        for (int i = 0; i < 6; i++) rs.add(t, "k" + i, i);
        assert rs.indexed(t);
        rs.add(t, a, 1);
        rs.add(t, a, 2);
        rs.add(t, b, 3);
        assert rs.size() == 8;   // a once, b once, by identity
        rs.add(t, "k1", 9);
        assert rs.size() == 8;
    }

    private static UiRetain.Record record() {
        GenericSpriteRenderState s = state();
        put(s, 0, TextureDraw.Type.glDraw, 1f);
        UiRetain.Record r = new UiRetain.Record();
        r.slice = UiSlice.record(s, 0, 1, null);
        r.geometry = new UiRetain.Geometry();
        r.stencilIn = 2;
        r.stencilOut = 3;
        r.epoch = 7;
        r.fbo = true;
        return r;
    }

    private static final BiFunction<Object, Object, Object> NO_READS = (t, k) -> null;

    static void retainNeedsSameStencil() {
        UiRetain.Record r = record();
        assert UiRetain.canReplay(r, 2, 7, true, new UiRetain.Geometry(), NO_READS);
        assert !UiRetain.canReplay(r, 1, 7, true, new UiRetain.Geometry(), NO_READS);
        assert !UiRetain.canReplay(r, 3, 7, true, new UiRetain.Geometry(), NO_READS);
    }

    static void retainRejectsSliceOnError() {
        UiRetain.Record r = record();
        r.errorSeen = true;
        assert !UiRetain.canReplay(r, 2, 7, true, new UiRetain.Geometry(), NO_READS);
        r.errorSeen = false;
        r.slice = null;   // the slice was rejected at record time
        assert !UiRetain.canReplay(r, 2, 7, true, new UiRetain.Geometry(), NO_READS);
    }

    static void retainVolatileNeverReplays() {
        UiRetain.Record r = record();
        r.volatileSeen = true;
        assert !UiRetain.canReplay(r, 2, 7, true, new UiRetain.Geometry(), NO_READS);
    }

    static void retainNeedsSameEpochFboGeometryReads() {
        UiRetain.Record r = record();
        UiRetain.Geometry g = new UiRetain.Geometry();
        assert !UiRetain.canReplay(r, 2, 8, true, g, NO_READS);    // epoch bumped
        assert !UiRetain.canReplay(r, 2, 7, false, g, NO_READS);   // FBO flag flipped
        UiRetain.Geometry moved = new UiRetain.Geometry();
        moved.absX = 5;
        assert !UiRetain.canReplay(r, 2, 7, true, moved, NO_READS);
        UiRetain.Geometry nan = new UiRetain.Geometry();
        nan.absY = Double.NaN;
        UiRetain.Geometry nan2 = new UiRetain.Geometry();
        nan2.absY = Double.NaN;
        r.geometry = nan2;
        assert UiRetain.canReplay(r, 2, 7, true, nan, NO_READS);   // NaN equals itself here
        r.geometry = new UiRetain.Geometry();
        Object t = new Object();
        r.reads.add(t, "k", 1.0);
        assert UiRetain.canReplay(r, 2, 7, true, g, (tt, k) -> 1.0);
        assert !UiRetain.canReplay(r, 2, 7, true, g, (tt, k) -> 2.0);
    }

    static void retainGeometryOfElement() {
        zombie.ui.UIElement e = new zombie.ui.UIElement();
        UiRetain.Geometry a = UiRetain.Geometry.of(e);
        assert a.equals(UiRetain.Geometry.of(e));
        e.setX(12.0);
        assert !a.equals(UiRetain.Geometry.of(e));
        UiRetain.Geometry b = UiRetain.Geometry.of(e);
        e.setVisible(!e.isVisible());
        assert !b.equals(UiRetain.Geometry.of(e));
        zombie.ui.UIElement kid = new zombie.ui.UIElement();
        UiRetain.Geometry c = UiRetain.Geometry.of(e);
        e.AddChild(kid);
        assert !c.equals(UiRetain.Geometry.of(e));   // a child added
    }

    static void retainNotesFillOpenRecord() throws ReflectiveOperationException {
        UiRetain.Record r = new UiRetain.Record();
        UiRetain.openForTest(r);
        try {
            Object t = new Object();
            UiRetain.noteRead(t, "k", 1.0);
            assert r.reads.size() == 1;
            java.util.ArrayList<Object> list = new java.util.ArrayList<>(List.of(10, 20));
            se.krka.kahlua.integration.expose.caller.MethodCaller size =
                new se.krka.kahlua.integration.expose.caller.MethodCaller(java.util.ArrayList.class.getMethod("size"), null, true);
            se.krka.kahlua.integration.expose.caller.MethodCaller get =
                new se.krka.kahlua.integration.expose.caller.MethodCaller(java.util.ArrayList.class.getMethod("get", int.class), null, true);
            se.krka.kahlua.integration.expose.caller.MethodCaller add =
                new se.krka.kahlua.integration.expose.caller.MethodCaller(java.util.ArrayList.class.getMethod("add", Object.class), null, true);
            UiRetain.noteCall(size, list, new Object[0]);
            UiRetain.noteAnswer(2);
            UiRetain.callExit();
            Object[] args = {0};
            UiRetain.noteCall(get, list, args);
            args[0] = 1;   // Kahlua reuses its argument arrays
            UiRetain.noteAnswer(10);
            UiRetain.callExit();
            UiRetain.noteCall(add, list, new Object[] {5});   // not a getter: an effect, not recorded
            UiRetain.callExit();
            assert r.nCalls == 2 && ((Object[]) r.calls[1].args)[0].equals(0);
            assert UiRetain.callsSame(r);
            list.set(0, 11);   // get(0) answers differently now
            assert !UiRetain.callsSame(r);
            list.set(0, 10);
            assert UiRetain.callsSame(r);
            list.add(7);       // size differs
            assert !UiRetain.callsSame(r);
            UiRetain.noteVolatile();
            UiRetain.noteError();
            assert r.volatileSeen && r.errorSeen;
            UiRetain.noteItemIcon(null);   // no item: nothing, no throw
        } finally { UiRetain.closeForTest(); }
    }

    static void retainSuspendedNotesNothing() {
        UiRetain.Record r = new UiRetain.Record();
        UiRetain.openForTest(r);
        try {
            UiRetain.suspended = true;
            UiRetain.noteRead(new Object(), "k", 1.0);
            UiRetain.noteVolatile();
            UiRetain.noteError();
            assert r.reads.size() == 0 && !r.volatileSeen && !r.errorSeen;
        } finally { UiRetain.suspended = false; UiRetain.closeForTest(); }
        UiRetain.noteRead(new Object(), "k", 1.0);   // nothing open: nothing
        assert r.reads.size() == 0;
    }

    static void retainMouseNeedsSamePosition() throws ReflectiveOperationException {
        UiRetain.Record r = record();
        assert UiRetain.mouseClear(r, 1, 1);   // no mouse read: any position
        r.mouseSeen = true;
        r.mouseX = 10;
        r.mouseY = 20;
        assert UiRetain.mouseClear(r, 10, 20) && !UiRetain.mouseClear(r, 11, 20) && !UiRetain.mouseClear(r, 10, 19);
        // a mouse-kind call during a record stores the position and its answer is not "unverifiable"
        UiRetain.Record n = new UiRetain.Record();
        UiRetain.openForTest(n);
        try {
            se.krka.kahlua.integration.expose.caller.MethodCaller m = new se.krka.kahlua.integration.expose.caller.MethodCaller(
                Mouseish.class.getMethod("getMouseX"), null, false);
            UiRetain.noteCall(m, null, new Object[0]);
            UiRetain.noteAnswer(5);
            UiRetain.callExit();
            assert n.mouseSeen && !n.volatileSeen && n.nCalls == 0;
        } finally { UiRetain.closeForTest(); }
    }

    public static final class Mouseish { public static int getMouseX() { return 5; } }

    public static final class Holder { public final Object[][] v = new Object[][]{ new Object[]{1.0, 2.0} }; public Object[][] getV() { return v; } }

    // the recorded answer is copied deeply, so a nested array mutated in place after the record fails the compare (G2-42)
    static void retainAnswerClonesNestedArrays() throws ReflectiveOperationException {
        UiRetain.Record r = new UiRetain.Record();
        UiRetain.openForTest(r);
        try {
            Holder h = new Holder();
            se.krka.kahlua.integration.expose.caller.MethodCaller getV =
                new se.krka.kahlua.integration.expose.caller.MethodCaller(Holder.class.getMethod("getV"), null, true);
            UiRetain.noteCall(getV, h, new Object[0]);
            UiRetain.noteAnswer(h.v);
            UiRetain.callExit();
            assert r.nCalls == 1 && UiRetain.callsSame(r);
            h.v[0][0] = 9.0;   // in-place: the fresh invoke returns an array that wraps the same mutated slots
            assert !UiRetain.callsSame(r);
        } finally { UiRetain.closeForTest(); }
    }

    // nesting deeper than the pending table cannot attribute answers: the record keeps nothing (G2-43)
    static void retainDeepNestingKeepsNothing() throws ReflectiveOperationException {
        se.krka.kahlua.integration.expose.caller.MethodCaller size =
            new se.krka.kahlua.integration.expose.caller.MethodCaller(java.util.ArrayList.class.getMethod("size"), null, true);
        java.util.ArrayList<Object> list = new java.util.ArrayList<>(List.of(1));
        UiRetain.Record r = new UiRetain.Record();
        UiRetain.openForTest(r);
        try {
            for (int i = 0; i < 128; i++) UiRetain.noteCall(size, list, new Object[0]);
            assert r.volatileSeen;   // marked at the 65th noteCall, when depth passes the pending table
            UiRetain.Record r2 = new UiRetain.Record();
            UiRetain.openForTest(r2);   // a fresh frame: aborted brackets, answers attribute exactly again
            for (int i = 0; i < 64; i++) UiRetain.noteCall(size, list, new Object[0]);   // at capacity is still fine
            UiRetain.noteAnswer(1);
            assert !r2.volatileSeen && r2.nCalls == 64 && r2.calls[63].answered;   // the innermost got its answer
        } finally { UiRetain.closeForTest(); }
    }

    // a void Java call on a recorded element between frames mutates it invisibly: the kept picture is dropped (G2-44)
    static void retainVoidCallBetweenFramesDropsPicture() {
        zombie.ui.UIElement e = new zombie.ui.UIElement();
        UiRetain.openForTest(new UiRetain.Record());
        try {
            UiRetain.any = true;
            UiRetain.Record r = record();
            UiRetain.putRecordForTest(e, r);
            UiRetain.callTrackEnter(e);
            UiRetain.callTrackExit();            // a void call (no answer): the picture is dropped
            assert r.slice == null;
            UiRetain.Record r2 = record();
            UiRetain.putRecordForTest(e, r2);
            UiRetain.callTrackEnter(e);
            UiRetain.callTrackAnswer();          // a getter: answered, the picture stays
            UiRetain.callTrackExit();
            assert r2.slice != null;
            UiRetain.openForTest(new UiRetain.Record(), e, null);   // e renders itself: its own call is what the record keeps
            UiRetain.Record r3 = record();
            UiRetain.putRecordForTest(e, r3);
            UiRetain.callTrackEnter(e);
            UiRetain.callTrackExit();
            assert r3.slice != null;
            UiRetain.callTrackEnter(new Object());   // not an element: nothing to look up, no throw
            UiRetain.callTrackExit();
        } finally { UiRetain.any = false; UiRetain.closeForTest(); }
    }

    public static class Over extends zombie.ui.UIElement { public void render() { } }
    public static class Sub extends Over { }

    static void retainJavaRenderOverrideIsLive() {
        assert !UiRetain.hasJavaRender(new zombie.ui.UIElement());
        assert UiRetain.hasJavaRender(new Over()) && UiRetain.hasJavaRender(new Sub());
        zombie.ui.UIElement p = new zombie.ui.UIElement();
        zombie.ui.UIElement mid = new zombie.ui.UIElement();
        p.AddChild(mid);
        assert !UiRetain.hasJavaRender(p);
        mid.AddChild(new Over());   // a grandchild; it need not call super.render() to count
        assert UiRetain.hasJavaRender(p);
    }

    static void retainUnverifiableAnswerIsVolatile() throws ReflectiveOperationException {
        java.util.ArrayList<Object> list = new java.util.ArrayList<>(List.of(1));
        se.krka.kahlua.integration.expose.caller.MethodCaller add =
            new se.krka.kahlua.integration.expose.caller.MethodCaller(java.util.ArrayList.class.getMethod("add", Object.class), null, true);
        se.krka.kahlua.integration.expose.caller.MethodCaller size =
            new se.krka.kahlua.integration.expose.caller.MethodCaller(java.util.ArrayList.class.getMethod("size"), null, true);
        UiRetain.Record r = new UiRetain.Record();
        UiRetain.openForTest(r);
        try {
            UiRetain.noteCall(add, list, new Object[] {2});   // a void-like effect that pushes nothing
            UiRetain.callExit();
            assert !r.volatileSeen;
            UiRetain.noteCall(add, list, new Object[] {3});
            UiRetain.noteAnswer(true);                         // an answer nobody can re-read
            UiRetain.callExit();
            assert r.volatileSeen;
            r.volatileSeen = false;
            Object[] arr = {"a", 1.0};
            UiRetain.noteCall(size, list, new Object[0]);
            UiRetain.noteAnswer(arr);
            UiRetain.callExit();
            arr[0] = "changed";
            assert !r.volatileSeen && ((Object[]) r.calls[0].answer)[0].equals("a");   // a copy
        } finally { UiRetain.closeForTest(); }
        assert UiRetain.sameAnswer(new String[] {"a"}, new String[] {new String("a")});
        assert !UiRetain.sameAnswer(new String[] {"a"}, new String[] {"b"}) && !UiRetain.sameAnswer(new String[] {"a"}, new String[0]);
        assert UiRetain.sameAnswer(new Object[] {1.0, new String[] {"x"}}, new Object[] {1.0, new String[] {"x"}});
    }

    static void retainRenderWriteIsVolatile() {
        se.krka.kahlua.j2se.KahluaTableImpl t = new se.krka.kahlua.j2se.KahluaTableImpl(new HashMap<>());
        t.rawset("k", 1.0);
        UiRetain.Record r = new UiRetain.Record();
        UiRetain.openForTest(r);
        try {
            UiRetain.noteWrite(t, "k", 1.0);        // idempotent: the same value again
            assert !r.volatileSeen;
            UiRetain.noteWrite(t, "k", 2.0);
            assert r.volatileSeen;
            r.volatileSeen = false;
            UiRetain.noteWrite(t, "fresh", 1.0);    // a new key
            assert r.volatileSeen && r.reads.size() == 0;   // the check read itself was not noted
        } finally { UiRetain.closeForTest(); }
    }

    // enter/exit stay balanced and nothing is kept when an error was logged or the render threw
    static void retainBalanceOnErrorAndThrow() {
        zombie.ui.UIElement root = new zombie.ui.UIElement(), kid = new zombie.ui.UIElement();
        GenericSpriteRenderState s = state();
        put(s, 0, TextureDraw.Type.glDraw, 1f);
        s.numSprites = 1;
        var saved = UiRetain.populating;
        boolean savedAny = UiRetain.any;
        UiRetain.populating = () -> s;
        UiRetain.any = true;
        try {
            for (int mode = 0; mode < 3; mode++) {   // 0 clean, 1 error noted, 2 threw
                UiRetain.Record r = new UiRetain.Record();
                r.geometry = UiRetain.Geometry.of(root);
                UiRetain.openForTest(r, root, s);
                s.numSprites = 1;
                assert !UiRetain.onRenderEnter(kid) && UiRetain.depthForTest() == 1;
                if (mode == 1) UiRetain.noteError();
                UiRetain.onRenderExit(kid, false);
                assert UiRetain.depthForTest() == 0 && UiRetain.openForTest();
                UiRetain.onRenderExit(root, mode == 2);
                assert !UiRetain.openForTest() && UiRetain.depthForTest() == 0 && !UiRetain.noting;
                assert (r.slice != null) == (mode == 0) : "mode " + mode;
                assert r.nKids == 1;
            }
        } finally { UiRetain.populating = saved; UiRetain.any = savedAny; UiRetain.closeForTest(); }
    }

    static void retainExcludeAndModsFilter() {
        Set<String> ex = UiRetain.parseNames(" ObjectTooltip, ISToolTip ,,ISToolTipInv");
        assert ex.equals(Set.of("ObjectTooltip", "ISToolTip", "ISToolTipInv"));
        assert UiRetain.excluded(ex, "ObjectTooltip", null) && UiRetain.excluded(ex, "UIElement", "ISToolTipInv");
        assert !UiRetain.excluded(ex, "UIElement", "ISPanel") && !UiRetain.excluded(ex, "UIElement", null);
        assert UiRetain.gameFile(null) && UiRetain.gameFile("media/lua/client/ISUI/ISInventoryPane.lua");
        assert UiRetain.gameFile("/home/u/ProjectZomboid/projectzomboid/media/lua/client/ISUI/ISPanel.lua");
        assert !UiRetain.gameFile("mods/x/media/lua/client/MyWin.lua");
        assert !UiRetain.gameFile("/steam/steamapps/workshop/content/108600/1/mods/Y/media/lua/client/W.lua");
        assert !UiRetain.gameFile("C:\\steam\\steamapps\\workshop\\content\\1\\mods\\Y\\media\\lua\\W.lua");
        assert !UiRetain.gameFile("somewhere/else.lua");
    }

    static void retainSettingsAndInit() {
        SelfTest.load("enabled=true\nuiRetainExclude=A,B\n");
        assert Settings.text("uiRetainExclude").equals("A,B") && Settings.text("zoomEase").equals("0.25,0.1,0.25,1.0");
        assert Settings.flag("uiVerify") && Settings.flag("uiRetainedMods") && !Settings.flag("uiRetained") && !Settings.flag("uiRetainCheck");
        UiRetain.init();
        assert !UiRetain.guard.on && !UiRetain.check.on;
        SelfTest.load("enabled=true\nuiRetained=true\n");
        UiRetain.init();
        assert UiRetain.guard.on && UiRetain.excludedNames().equals(Set.of("ObjectTooltip", "ISToolTip", "ISToolTipInv", "ISEquippedItem")) : "the default list plus the always-live windows";
        SelfTest.load("enabled=true\nuiRetained=true\nuiVerify=false\n");
        UiRetain.init();
        assert !UiRetain.guard.on;   // uiRetained needs uiVerify: one log line, retain stays off
        SelfTest.load("enabled=false\n");
        UiRetain.init();
        assert !UiRetain.guard.on;
    }

    // a replay that throws, again and again until the guard trips, leaves the queue, the open state and the read set clean
    static void retainReplayThrowLeavesNothingOpen() {
        GenericSpriteRenderState s = state();
        put(s, 0, TextureDraw.Type.glDraw, 1f);
        UiSlice bad = UiSlice.record(s, 0, 1, null);
        bad.entries = null;   // replay throws
        UiRetain.Record r = record();
        boolean g = UiRetain.guard.on, c = UiRetain.check.on, a = UiRetain.any;
        UiRetain.guard.on = true;
        UiRetain.any = true;
        try {
            for (int i = 0; i < 5; i++) {
                s.numSprites = 3;
                UiRetain.openForTest(r, new Object(), s);
                UiRetain.noteRead(new Object(), "k", 1.0);
                assert !UiRetain.tryReplay(r, bad, s);
                assert s.numSprites == 3 && !UiRetain.noting && !UiRetain.openForTest() && UiRetain.depthForTest() == 0;
            }
            assert !UiRetain.guard.on && !UiRetain.any;
            UiRetain.openForTest(r, new Object(), s);
            UiRetain.noteRead(new Object(), "k", 1.0);
            r.reads.clear();
            assert UiRetain.noting;   // sanity: openForTest itself still opens
        } finally { UiRetain.closeForTest(); UiRetain.guard.on = g; UiRetain.check.on = c; UiRetain.any = a; }
        assert !UiRetain.noting;
    }

    // ---- uiRetainedChildren ----

    static void retainControlsSnapshot() {
        zombie.ui.UIElement a = new zombie.ui.UIElement(), b = new zombie.ui.UIElement(), c = new zombie.ui.UIElement();
        Object[] rec = {a, b};
        assert UiRetain.sameControls(rec, new java.util.ArrayList<>(List.of(a, b)));
        assert UiRetain.sameControls(new Object[0], new java.util.ArrayList<>()) && UiRetain.sameControls(new Object[0], null);
        assert !UiRetain.sameControls(rec, new java.util.ArrayList<>(List.of(a)));          // one removed
        assert !UiRetain.sameControls(rec, new java.util.ArrayList<>(List.of(a, b, c)));    // one added
        assert !UiRetain.sameControls(rec, new java.util.ArrayList<>(List.of(b, a)));       // swapped
        assert !UiRetain.sameControls(rec, new java.util.ArrayList<>(List.of(a, c)));       // replaced
    }

    private static UiSlice seg(GenericSpriteRenderState s, float x) {
        s.numSprites = 0;
        put(s, 0, TextureDraw.Type.glDraw, x);
        return UiSlice.record(s, 0, 1, null);
    }

    // a parent replays piece 0, runs the stock loop over its live controls, then the last piece, with the recorded stencil level
    static void segmentsReplayOrder() {
        GenericSpriteRenderState s = state();
        UiRetain.Record r = new UiRetain.Record();
        zombie.ui.UIElement e = new zombie.ui.UIElement(), c1 = new zombie.ui.UIElement(), c2 = new zombie.ui.UIElement();
        e.AddChild(c1);
        e.AddChild(c2);
        UiSlice p0 = seg(s, 10f), p2 = seg(s, 12f);
        s.numSprites = 0;
        UiSlice p1 = UiSlice.record(s, 0, 0, null);   // between children nothing is drawn
        r.addKid(c1);
        r.addKid(c2);
        r.putSeg(0, p0, 1, 2);
        r.putSeg(1, p1, 2, 2);
        r.putSeg(2, p2, 2, 4);
        r.stencilOut = 4;
        r.slice = p0;
        s.numSprites = 0;
        List<String> log = new java.util.ArrayList<>();
        UiRetain.walk(r, s, e, kid -> {
            log.add((kid == c1 ? "c1@" : "c2@") + UiRetain.stencilForTest());
            put(s, s.numSprites, TextureDraw.Type.glDraw, kid == c1 ? 20f : 21f);   // the child draws live
            s.numSprites++;
        });
        assert log.equals(List.of("c1@2", "c2@2")) : log;
        assert s.numSprites == 4;
        float[] want = {10f, 20f, 21f, 12f};
        for (int i = 0; i < 4; i++) assert s.sprite[i].x0 == want[i] : i + " " + s.sprite[i].x0;
        assert UiRetain.stencilForTest() == 4 && r.slice != null;
        // a child that leaves another stencil level than recorded: the parent is drawn again next frame
        s.numSprites = 0;
        UiRetain.walk(r, s, e, kid -> UiRetain.setStencilForTest(9));
        assert r.slice == null;
        UiRetain.setStencilForTest(0);
        // the loop reads the live list: a control added since is rendered too
        List<zombie.ui.UIElement> seen = new java.util.ArrayList<>();
        e.AddChild(new zombie.ui.UIElement());
        s.numSprites = 0;
        UiRetain.walk(r, s, e, seen::add);
        assert seen.size() == 3;
        UiRetain.setStencilForTest(0);
    }

    // ---- fake hierarchy: the advice around UIElement.render, with bodies standing in for the Lua prerender/render ----

    private static final class Rig {
        final GenericSpriteRenderState s = state();
        final Map<zombie.ui.UIElement, Runnable> bodies = new HashMap<>();
        final Map<zombie.ui.UIElement, Integer> ran = new HashMap<>();
        final List<zombie.ui.UIElement> order = new java.util.ArrayList<>();
        final Map<zombie.ui.UIElement, float[]> outside = new HashMap<>();   // an override's draws before and after super.render()

        void draw(float x) { put(s, s.numSprites, TextureDraw.Type.glDraw, x); s.numSprites++; }

        /** Stock render of a parent: own draw, the children loop, own draw. */
        Runnable parent(zombie.ui.UIElement e, float before, float after) {
            return () -> {
                draw(before);
                java.util.ArrayList<zombie.ui.UIElement> cs = e.getControls();
                for (int i = 0; i < cs.size(); i++) render(cs.get(i));
                draw(after);
            };
        }

        Runnable leaf(float x) { return () -> draw(x); }

        void render(zombie.ui.UIElement e) {
            float[] ob = outside.get(e);
            if (ob != null) draw(ob[0]);
            try { hooked(e); } finally { if (ob != null) draw(ob[1]); }
        }

        private void hooked(zombie.ui.UIElement e) {
            Object r = UiPatches.onElementRenderEnter(e);
            Throwable thrown = null;
            try {
                if (r == null) {
                    ran.merge(e, 1, Integer::sum);
                    order.add(e);
                    if (Boolean.TRUE.equals(e.isVisible())) bodies.get(e).run();
                }
            } finally { UiPatches.onElementRenderExit(e, r, thrown); }
        }

        int count(zombie.ui.UIElement e) { return ran.getOrDefault(e, 0); }

        float[] xs() {
            float[] x = new float[s.numSprites];
            for (int i = 0; i < x.length; i++) x[i] = s.sprite[i].x0;
            return x;
        }

        void frame(zombie.ui.UIElement top) {
            s.numSprites = 0;
            UiTiming.uiEnter();
            render(top);
            UiTiming.uiExit();
        }
    }

    private interface Body { void run(Rig rig) throws Exception; }

    private static void withChildren(Rig rig, Body b) { with(rig, true, b); }

    private static void with(Rig rig, boolean kids, Body b) {
        var savedPop = UiRetain.populating;
        var savedPlaying = UiRetain.playing;
        var savedRender = UiRetain.renderChild;
        boolean any = UiRetain.any, ch = UiRetain.children, g = UiRetain.guard.on, c = UiRetain.check.on, t = UiTiming.guard.on;
        Thread mt = FrameClock.mainThread;
        FrameClock.mainThread = Thread.currentThread();
        UiRetain.closeForTest();
        UiRetain.populating = () -> rig.s;
        UiRetain.playing = () -> true;
        UiRetain.renderChild = rig::render;
        UiRetain.guard.on = true;
        UiRetain.check.on = false;
        UiRetain.any = true;
        UiRetain.children = kids;
        UiTiming.guard.on = true;
        UiRetain.bumpEpoch();
        try { b.run(rig); }
        catch (Exception e) { throw new AssertionError(e); }
        finally {
            UiRetain.closeForTest();
            UiRetain.populating = savedPop; UiRetain.playing = savedPlaying; UiRetain.renderChild = savedRender;
            UiRetain.any = any; UiRetain.children = ch; UiRetain.guard.on = g; UiRetain.check.on = c; UiTiming.guard.on = t;
            FrameClock.mainThread = mt;
            UiRetain.bumpEpoch();
        }
    }

    // ---- cheap children (Plan 33 G2) ----

    static void cheapChildDecision() {
        SlackWork.Cost fresh = new SlackWork.Cost(), verify = new SlackWork.Cost();
        assert !UiRetain.cheap(fresh, verify, 2000, false) && !UiRetain.cheap(fresh, verify, 2000, true);   // never timed: recorded
        fresh.learn(1500);
        assert UiRetain.cheap(fresh, verify, 2000, false) && !UiRetain.cheap(fresh, verify, 1000, false) && !UiRetain.cheap(fresh, verify, 0, false);
        assert UiRetain.cheap(fresh, verify, 2000, true);                        // learned, no check timed yet: the cutoff decides
        verify.learn(900);
        assert !UiRetain.cheap(fresh, verify, 2000, true) && UiRetain.cheap(fresh, verify, 2000, false);
        verify = new SlackWork.Cost(); verify.learn(4000);
        fresh = new SlackWork.Cost(); fresh.learn(3000);                         // over the cutoff, but cheaper than checking it
        assert UiRetain.cheap(fresh, verify, 2000, true) && !UiRetain.cheap(fresh, verify, 2000, false);
        assert !UiRetain.cheap(fresh, verify, 0, true);                          // 0 turns both off
    }

    static void cheapChildRendersFresh() {
        long saved = UiRetain.cheapNs;
        var savedClock = UiRetain.clock;
        long[] now = {1_000_000_000L};
        UiRetain.clock = () -> now[0];
        UiRetain.cheapNs = 2000;
        try {
            Rig rig = new Rig();
            zombie.ui.UIElement p = new zombie.ui.UIElement(), cheap = new zombie.ui.UIElement(), dear = new zombie.ui.UIElement();
            p.AddChild(cheap);
            p.AddChild(dear);
            boolean[] volatileRead = {false};
            rig.bodies.put(p, rig.parent(p, 1f, 4f));
            rig.bodies.put(cheap, () -> { now[0] += 500; if (volatileRead[0]) UiRetain.noteVolatile(); rig.draw(2f); });
            rig.bodies.put(dear, () -> { now[0] += 5000; rig.draw(3f); });
            withChildren(rig, r -> {
                r.frame(p);                                                   // nothing timed yet: all three recorded
                r.frame(p);
                assert r.count(p) == 1 && r.count(dear) == 1 : r.count(p) + " " + r.count(dear);
                assert r.count(cheap) == 2;                                   // drawn live under its replayed parent
                assert java.util.Arrays.equals(r.xs(), new float[] {1f, 2f, 3f, 4f}) : java.util.Arrays.toString(r.xs());
                // under a parent that records, the cheap child's notes are the parent's: a volatile read keeps the parent live
                volatileRead[0] = true;
                p.setWidth(77);
                r.frame(p);
                r.frame(p);
                assert r.count(p) == 3 && r.count(cheap) == 4 && r.count(dear) == 1 : r.count(p) + " " + r.count(cheap) + " " + r.count(dear);
            });
        } finally { UiRetain.cheapNs = saved; UiRetain.clock = savedClock; }
    }

    // ---- uiAnimate ----

    private static void animated(boolean kids, java.util.function.BiConsumer<Rig, long[]> b) {
        boolean a = UiRetain.animate;
        var c = UiRetain.clock;
        long[] now = {1_000_000_000L};
        UiRetain.animate = true;
        UiRetain.clock = () -> now[0];
        try { Rig rig = new Rig(); with(rig, kids, r -> b.accept(r, now)); }
        finally { UiRetain.animate = a; UiRetain.clock = c; }
    }

    /** One window drawing a value no read watches (a Lua upvalue): only its geometry change makes it redraw. */
    private static zombie.ui.UIElement window(Rig rig, float[] v) {
        zombie.ui.UIElement e = new zombie.ui.UIElement();
        rig.bodies.put(e, () -> rig.draw(v[0]));
        return e;
    }

    static void motionStartsOnChange() {
        for (boolean kids : new boolean[] {false, true}) animated(kids, (rig, now) -> {
            float[] v = {1f};
            zombie.ui.UIElement e = window(rig, v);
            rig.frame(e);
            rig.frame(e);
            assert rig.count(e) == 1;   // kept and replayed
            v[0] = 2f;
            e.setX(5.0);   // a geometry change: a fresh render, and it differs from the one before
            now[0] += 1_000_000L;
            rig.frame(e);
            assert rig.count(e) == 2 && rig.xs()[0] == 2f;
            v[0] = 3f;   // nothing a read sees: stock replay would show 2
            now[0] += 5_000_000L;
            rig.frame(e);
            assert rig.count(e) == 3 && rig.xs()[0] == 3f : "kids=" + kids + " count " + rig.count(e);
            v[0] = 4f;
            now[0] += 5_000_000L;
            rig.frame(e);
            assert rig.count(e) == 4 && rig.xs()[0] == 4f;
        });
    }

    static void motionEndsOnIdentical() {
        for (boolean kids : new boolean[] {false, true}) animated(kids, (rig, now) -> {
            float[] v = {1f};
            zombie.ui.UIElement e = window(rig, v);
            rig.frame(e);
            v[0] = 2f;
            e.setX(5.0);
            now[0] += 1_000_000L;
            rig.frame(e);
            now[0] += 5_000_000L;
            rig.frame(e);   // motion render: identical to the one before
            assert rig.count(e) == 3;
            now[0] += 5_000_000L;
            rig.frame(e);   // motion over: replayed
            now[0] += 5_000_000L;
            rig.frame(e);
            assert rig.count(e) == 3 : "kids=" + kids;
        });
    }

    static void motionNeedsRecord() {
        UiRetain.Record r = new UiRetain.Record();
        r.changeRun = 3;
        r.lastChange = 100;
        assert !UiRetain.moving(r, 101);   // no kept picture
        r.slice = UiSlice.record(state(), 0, 0, null);
        assert UiRetain.moving(r, 101);
        r.changeRun = 0;
        assert !UiRetain.moving(r, 101);
        // off: stock replay of the same stale window
        animated(false, (rig, now) -> {
            UiRetain.animate = false;
            float[] v = {1f};
            zombie.ui.UIElement e = window(rig, v);
            rig.frame(e);
            v[0] = 2f;
            e.setX(5.0);
            rig.frame(e);
            v[0] = 3f;
            rig.frame(e);
            assert rig.count(e) == 2 && rig.xs()[0] == 2f;
        });
    }

    static void motionExpires100ms() {
        for (boolean kids : new boolean[] {false, true}) animated(kids, (rig, now) -> {
            float[] v = {1f};
            zombie.ui.UIElement e = window(rig, v);
            rig.frame(e);
            v[0] = 2f;
            e.setX(5.0);
            now[0] += 1_000_000L;
            rig.frame(e);   // the change, at t0
            long t0 = now[0];
            v[0] = 3f;
            now[0] = t0 + 99_000_000L;
            rig.frame(e);   // 99 ms: still motion, redrawn (and it differs, which restarts the 100 ms)
            assert rig.count(e) == 3 && rig.xs()[0] == 3f;
            long t1 = now[0];
            v[0] = 4f;
            now[0] = t1 + 100_000_000L;
            rig.frame(e);   // exactly 100 ms after the last change: expired, stock replay of the stale 3
            assert rig.count(e) == 3 && rig.xs()[0] == 3f : "kids=" + kids;
        });
    }

    // ---- uiSlack ----

    private static void slacked(boolean kids, long[] room, java.util.function.BiConsumer<Rig, long[]> b) {
        boolean sl = UiRetain.slack;
        var rn = UiRetain.roomNs;
        UiRetain.slack = true;
        UiRetain.roomNs = () -> room[0];
        try { animated(kids, b); }
        finally { UiRetain.slack = sl; UiRetain.roomNs = rn; }
    }

    /** A window whose render takes 2 ms of the fake clock and draws a value no read watches. */
    private static zombie.ui.UIElement slow(Rig rig, long[] now, float[] v) {
        zombie.ui.UIElement e = new zombie.ui.UIElement();
        rig.bodies.put(e, () -> { now[0] += 2_000_000L; rig.draw(v[0]); });
        return e;
    }

    /** One UI frame: frameStart, then each window rendered in turn. */
    private static void uiFrame(Rig rig, zombie.ui.UIElement... es) {
        UiRetain.frameStart();
        rig.s.numSprites = 0;
        UiTiming.uiEnter();
        for (zombie.ui.UIElement e : es) rig.render(e);
        UiTiming.uiExit();
    }

    /** Puts a window in motion: a fresh render (cost learned), then an input change whose render differs. */
    private static void startMotion(Rig rig, long[] now, zombie.ui.UIElement e, float[] v) {
        uiFrame(rig, e);
        v[0] += 1f;
        e.setX(e.getX() + 5.0);
        now[0] += 1_000_000L;
        uiFrame(rig, e);
    }

    static void grantWithinRoom() {
        long[] room = {10_000_000L};
        for (boolean kids : new boolean[] {false, true}) slacked(kids, room, (rig, now) -> {
            float[] v = {1f}, w = {1f};
            zombie.ui.UIElement a = slow(rig, now, v), b = slow(rig, now, w);
            startMotion(rig, now, a, v);
            startMotion(rig, now, b, w);
            int ca = rig.count(a), cb = rig.count(b);
            v[0] += 1f;
            w[0] += 1f;
            room[0] = 10_000_000L;   // both fit
            now[0] += 1_000_000L;
            uiFrame(rig, a, b);
            assert rig.count(a) == ca + 1 && rig.count(b) == cb + 1 : "kids=" + kids;
            v[0] += 1f;
            w[0] += 1f;
            room[0] = 3_000_000L;   // one 2 ms redraw fits, the second does not: it keeps its picture
            now[0] += 1_000_000L;
            long d = UiRetain.statDenied;
            uiFrame(rig, a, b);
            assert rig.count(a) == ca + 2 && rig.count(b) == cb + 1 && UiRetain.statDenied == d + 1 : "kids=" + kids;
        });
    }

    static void deniedFloorRendersAtStockRate() {
        long[] room = {1_000_000L};
        for (boolean kids : new boolean[] {false, true}) slacked(kids, room, (rig, now) -> {
            float[] v = {1f};
            zombie.ui.UIElement e = slow(rig, now, v);
            startMotion(rig, now, e, v);
            int c = rig.count(e);
            v[0] += 1f;
            now[0] += 1_000_000L;   // 1 ms after its last fresh render: under 1/60 s, and no room
            float shown = rig.xs().length > 0 ? rig.xs()[0] : -1f;
            uiFrame(rig, e);
            assert rig.count(e) == c && rig.xs()[0] == v[0] - 1f : "kids=" + kids + " shown " + rig.xs()[0] + " was " + shown;
            now[0] += 17_000_000L;   // past 1/60 s since the last fresh render: it renders anyway
            uiFrame(rig, e);
            assert rig.count(e) == c + 1 && rig.xs()[0] == v[0] : "kids=" + kids;
        });
    }

    static void inputNotGated() {
        long[] room = {-5_000_000L};   // past the cap
        for (boolean kids : new boolean[] {false, true}) slacked(kids, room, (rig, now) -> {
            float[] v = {1f};
            zombie.ui.UIElement e = slow(rig, now, v);
            startMotion(rig, now, e, v);
            int c = rig.count(e);
            v[0] += 1f;
            e.setX(e.getX() + 9.0);   // input: the geometry changed
            now[0] += 1_000_000L;
            uiFrame(rig, e);
            assert rig.count(e) == c + 1 && rig.xs()[0] == v[0] : "kids=" + kids;
            // the same with no motion: an input redraw is never held
            float[] u = {1f};
            zombie.ui.UIElement q = slow(rig, now, u);
            uiFrame(rig, q);
            q.setX(3.0);
            now[0] += 1_000_000L;
            uiFrame(rig, q);
            assert rig.count(q) == 2;
        });
    }

    static void noCapNoGating() {
        long[] room = {Long.MAX_VALUE};   // no cap in force
        for (boolean kids : new boolean[] {false, true}) slacked(kids, room, (rig, now) -> {
            float[] v = {1f};
            zombie.ui.UIElement e = slow(rig, now, v);
            startMotion(rig, now, e, v);
            int c = rig.count(e);
            long d = UiRetain.statDenied;
            for (int i = 1; i <= 3; i++) {
                v[0] += 1f;
                now[0] += 1_000_000L;
                uiFrame(rig, e);
                assert rig.count(e) == c + i && rig.xs()[0] == v[0] : "kids=" + kids;
            }
            assert UiRetain.statDenied == d;
        });
        // the real source reads uncapped as no gating
        assert !SlackWork.active() && UiRetain.roomNs.getAsLong() == Long.MAX_VALUE;
    }

    // ---- uiSlackBudget=ema ----

    private static UiRetain.Budget settled() {
        var b = new UiRetain.Budget();
        for (int i = 0; i < 64; i++) { b.step(10_000_000L, 0); b.uiFrame(500_000L, 0); }
        return b;
    }

    static void emaBudgetCapped() {
        long got = settled().budgetNs(16_666_667L);
        assert Math.abs(got - 3_667_000L) <= 2_000 : got;
    }

    static void emaBudgetUncapped() {
        long got = settled().budgetNs(0);
        assert Math.abs(got - 1_500_000L) <= 2_000 : got;
    }

    static void emaNoSampleZero() {
        var b = new UiRetain.Budget();
        assert !b.sampled() && b.budgetNs(16_666_667L) == 0 && b.budgetNs(0) == 0;
        boolean was = UiRetain.emaBudget;
        long frame = UiRetain.frameBudget;
        UiRetain.emaBudget = true;
        UiRetain.frameBudget = 0;
        try {
            UiRetain.Record r = new UiRetain.Record();
            r.cost.learn(2_000_000L);
            assert UiRetain.holds(r, 1_000_000L) : "no base sample: a hover render waits";
            assert !UiRetain.holds(r, 1_000_000L + UiRetain.STOCK_NS) : "the floor render runs at the stock rate";
        } finally { UiRetain.emaBudget = was; UiRetain.frameBudget = frame; }
    }

    static void emaWeightEighth() {
        var b = new UiRetain.Budget();
        b.step(0, 0);   // seeded at 0
        b.step(8_000_000L, 0);
        assert b.budgetNs(1_000_000_000L) == (long) (1_000_000_000L * 0.85 - 1_000_000L) : b.budgetNs(1_000_000_000L);
    }

    static void emaExcludesFresh() {
        var b = new UiRetain.Budget();
        b.step(10_000_000L, 4_000_000L);
        assert b.budgetNs(100_000_000L) == (long) (100_000_000L * 0.85 - 6_000_000L) : b.budgetNs(100_000_000L);
    }

    // ---- uiMoveReplay ----

    private static void moving(java.util.function.BiConsumer<Rig, long[]> b) {
        boolean m = UiRetain.moveReplay;
        var c = UiRetain.clock;
        long[] now = {1_000_000_000L};
        UiRetain.moveReplay = true;
        UiRetain.clock = () -> now[0];
        try { Rig rig = new Rig(); with(rig, false, r -> b.accept(r, now)); }
        finally { UiRetain.moveReplay = m; UiRetain.clock = c; }
    }

    private static void quad(Rig rig, double x, double y, int col) {
        TextureDraw d = rig.s.sprite[rig.s.numSprites++];
        d.type = TextureDraw.Type.glDraw;
        d.vars = null;
        d.tex = null;
        d.x0 = d.x1 = d.x2 = d.x3 = (float) x;
        d.y0 = d.y1 = d.y2 = d.y3 = (float) y;
        d.col0 = col;
    }

    /** A window that draws one quad at its absolute place, plus an offset and a colour the test controls. */
    private static zombie.ui.UIElement placed(Rig rig, double[] off, int[] col) {
        zombie.ui.UIElement e = new zombie.ui.UIElement();
        rig.bodies.put(e, () -> quad(rig, e.getAbsoluteX() + off[0], e.getAbsoluteY(), col[0]));
        return e;
    }

    private static void drag(Rig rig, long[] now, zombie.ui.UIElement e, double x) {
        e.setX(x);
        now[0] += 1_000_000L;
        rig.frame(e);
    }

    /** uiRetainedChildren: the window and each child learn on their own; a child that draws at a fixed place keeps rendering. */
    static void moveReplayChildren() {
        boolean m = UiRetain.moveReplay;
        var c = UiRetain.clock;
        long[] now = {1_000_000_000L};
        UiRetain.moveReplay = true;
        UiRetain.clock = () -> now[0];
        try {
            withChildren(new Rig(), rig -> {
                zombie.ui.UIElement p = new zombie.ui.UIElement(), follows = new zombie.ui.UIElement(), pinned = new zombie.ui.UIElement();
                p.AddChild(follows);
                p.AddChild(pinned);
                rig.bodies.put(p, () -> {
                    quad(rig, p.getAbsoluteX(), p.getAbsoluteY(), 1);
                    for (zombie.ui.UIElement k : p.getControls()) rig.render(k);
                    quad(rig, p.getAbsoluteX() + 1, p.getAbsoluteY(), 1);
                });
                rig.bodies.put(follows, () -> quad(rig, follows.getAbsoluteX(), follows.getAbsoluteY(), 2));
                rig.bodies.put(pinned, () -> quad(rig, 100, 100, 3));
                p.setX(10.0);
                rig.frame(p);
                drag(rig, now, p, 30.0);   // everything fresh once: learns
                assert rig.count(p) == 2 && rig.count(follows) == 2 && rig.count(pinned) == 2;
                long moved = UiRetain.statMoved;
                drag(rig, now, p, 50.0);
                assert rig.count(p) == 2 && rig.count(follows) == 2 : "the window and the child that follows it are replayed shifted";
                assert rig.count(pinned) == 3 : "a child that does not move with the window renders fresh";
                assert UiRetain.statMoved == moved + 2;
                float[] xs = rig.xs();
                assert xs.length == 4 && xs[0] == 50f && xs[1] == 50f && xs[2] == 100f && xs[3] == 51f : java.util.Arrays.toString(xs);
            });
        } finally { UiRetain.moveReplay = m; UiRetain.clock = c; }
    }

    static void learnInvarianceExact() {
        moving((rig, now) -> {
            double[] off = {0};
            int[] col = {1};
            zombie.ui.UIElement e = placed(rig, off, col);
            e.setX(10.0);
            rig.frame(e);
            assert !UiRetain.moveInvariantForTest(e);
            drag(rig, now, e, 30.0);   // a fresh render after a move: the old picture shifted, exactly
            assert rig.count(e) == 2 && UiRetain.moveInvariantForTest(e);
            long m = UiRetain.statMoved;
            drag(rig, now, e, 50.0);   // learned: drawn from the shifted record
            assert rig.count(e) == 2 && UiRetain.statMoved == m + 1 && rig.s.sprite[0].x0 == 50f && rig.s.sprite[0].x3 == 50f;
            rig.frame(e);   // stationary: the ordinary replay of the shifted record
            assert rig.count(e) == 2 && rig.s.sprite[0].x0 == 50f && UiRetain.statMoved == m + 1;
        });
        // positions within a pixel count as the same (text is drawn at rounded places), further do not; everything else is exact
        for (double off : new double[] {0.6, 1.1}) moving((rig, now) -> {
            double[] o = {0};
            zombie.ui.UIElement e = placed(rig, o, new int[] {1});
            e.setX(10.0);
            rig.frame(e);
            o[0] = off;
            drag(rig, now, e, 30.0);
            assert UiRetain.moveInvariantForTest(e) == (off < 1) : "off " + off;
        });
        moving((rig, now) -> {
            int[] col = {1};
            zombie.ui.UIElement e = placed(rig, new double[] {0}, col);
            e.setX(10.0);
            rig.frame(e);
            col[0] = 2;   // a colour is never within a tolerance
            drag(rig, now, e, 30.0);
            assert !UiRetain.moveInvariantForTest(e);
        });
    }

    static void mismatchClears() {
        moving((rig, now) -> {
            int[] col = {1};
            zombie.ui.UIElement e = placed(rig, new double[] {0}, col);
            e.setX(10.0);
            rig.frame(e);
            drag(rig, now, e, 30.0);
            assert UiRetain.moveInvariantForTest(e);
            col[0] = 7;
            now[0] += 20_000_000L;   // past the stock interval: the next move renders fresh, and the colour differs
            drag(rig, now, e, 40.0);
            assert rig.count(e) == 3 && !UiRetain.moveInvariantForTest(e);
            drag(rig, now, e, 50.0);   // not invariant: fresh again, and it equals the shift now
            assert rig.count(e) == 4 && UiRetain.moveInvariantForTest(e);
            // a size change forgets it too
            e.setWidth(77.0);
            drag(rig, now, e, 60.0);
            assert !UiRetain.moveInvariantForTest(e);
        });
    }

    static void childNeverQualifies() {
        zombie.ui.UIElement p = new zombie.ui.UIElement(), c = new zombie.ui.UIElement();
        p.AddChild(c);
        UiRetain.Geometry a = UiRetain.Geometry.of(c);
        c.setX(c.getX() + 8.0);
        UiRetain.Geometry b = UiRetain.Geometry.of(c);
        assert a.hasParent && UiRetain.Geometry.moveKind(a, b) == UiRetain.Geometry.NONE;
        assert UiRetain.Geometry.moveKind(UiRetain.Geometry.of(p), UiRetain.Geometry.of(p)) == UiRetain.Geometry.NONE;
        moving((rig, now) -> {
            rig.bodies.put(c, () -> quad(rig, c.getAbsoluteX(), c.getAbsoluteY(), 1));
            rig.frame(c);
            drag(rig, now, c, 20.0);
            drag(rig, now, c, 30.0);
            drag(rig, now, c, 40.0);
            assert rig.count(c) == 4 && !UiRetain.moveInvariantForTest(c);   // drawn fresh every time
        });
    }

    static void shiftAppliesToBoundsAndHash() {
        moving((rig, now) -> {
            zombie.ui.UIElement p = new zombie.ui.UIElement(), c = new zombie.ui.UIElement();
            p.AddChild(c);
            p.setX(10.0);
            c.setX(5.0);
            rig.bodies.put(p, () -> { quad(rig, p.getAbsoluteX(), p.getAbsoluteY(), 1); rig.render(c); });
            rig.bodies.put(c, () -> quad(rig, c.getAbsoluteX(), c.getAbsoluteY(), 2));
            rig.frame(p);
            drag(rig, now, p, 30.0);   // the child moved with it; the shifted old picture equals the new one
            assert UiRetain.moveInvariantForTest(p) && rig.count(p) == 2;
            drag(rig, now, p, 50.0);   // replayed: window and child quads both shifted, nothing ran
            assert rig.count(p) == 2 && rig.count(c) == 2 && rig.s.numSprites == 2;
            assert rig.s.sprite[0].x0 == 50f && rig.s.sprite[1].x0 == 55f : rig.s.sprite[0].x0 + " " + rig.s.sprite[1].x0;
            rig.frame(p);   // stationary: the record's geometry and the child's were shifted with it, so it replays
            assert rig.count(p) == 2 && rig.s.sprite[1].x0 == 55f;
            c.setX(9.0);   // the child alone moved inside: the window is not a plain move, it redraws
            rig.frame(p);
            assert rig.count(p) == 3 && rig.s.sprite[1].x0 == 59f;
        });
    }

    private static void balanced() {
        assert UiRetain.stackForTest() == 0 && !UiRetain.noting && !UiRetain.openForTest() && UiRetain.depthForTest() == 0;
        assert UiTiming.depthForTest() == 0;
    }

    // a clean parent replays its own pieces and calls its children in order; the children decide for themselves; everything stays balanced
    static void retainChildrenReplayBalanced() {
        Rig rig = new Rig();
        zombie.ui.UIElement p = new zombie.ui.UIElement(), c1 = new zombie.ui.UIElement(), c2 = new zombie.ui.UIElement();
        p.AddChild(c1);
        p.AddChild(c2);
        rig.bodies.put(p, rig.parent(p, 1f, 5f));
        rig.bodies.put(c1, rig.leaf(2f));
        rig.bodies.put(c2, rig.leaf(3f));
        withChildren(rig, r -> {
            r.frame(p);
            balanced();
            assert Arrays.equals(r.xs(), new float[] {1f, 2f, 3f, 5f}) : Arrays.toString(r.xs());
            assert r.count(p) == 1 && r.count(c1) == 1 && r.count(c2) == 1;
            r.frame(p);   // nothing changed: all three replay (the parent by its pieces, the children by the calls)
            balanced();
            assert Arrays.equals(r.xs(), new float[] {1f, 2f, 3f, 5f}) : Arrays.toString(r.xs());
            assert r.count(p) == 1 && r.count(c1) == 1 && r.count(c2) == 1 : "replayed " + r.count(p) + r.count(c1) + r.count(c2);
            c2.setX(40.0);   // one child moved: the parent stays replayable, the child decides for itself
            r.frame(p);
            balanced();
            assert r.count(p) == 1 && r.count(c1) == 1 && r.count(c2) == 2;
            assert Arrays.equals(r.xs(), new float[] {1f, 2f, 3f, 5f});
            r.frame(p);   // and settles again
            balanced();
            assert r.count(p) == 1 && r.count(c1) == 1 && r.count(c2) == 2;
            c1.setVisible(false);   // a hidden child draws nothing itself; the parent replays and calls it
            r.frame(p);
            balanced();
            assert r.count(p) == 1 && Arrays.equals(r.xs(), new float[] {1f, 3f, 5f}) : Arrays.toString(r.xs());
            c1.setVisible(true);
            r.frame(p);
            balanced();
            assert r.count(p) == 1 && Arrays.equals(r.xs(), new float[] {1f, 2f, 3f, 5f});
            p.AddChild(new zombie.ui.UIElement());   // the list changed: the parent runs stock
            rig.bodies.put(p.getControls().get(2), rig.leaf(4f));
            r.frame(p);
            balanced();
            assert r.count(p) == 2 && Arrays.equals(r.xs(), new float[] {1f, 2f, 3f, 4f, 5f}) : Arrays.toString(r.xs());
            // the child is called once per replayed parent and in list order
            r.order.clear();
            r.frame(p);
            assert r.order.isEmpty();
        });
    }

    // an override draws outside its super.render() (before and after): its parent is never kept, the override's own subtree still is
    static void retainOverrideChildKeepsParentLive() {
        Rig rig = new Rig();
        zombie.ui.UIElement p = new zombie.ui.UIElement(), o = new Over(), gc = new zombie.ui.UIElement();
        p.AddChild(o);
        o.AddChild(gc);
        float[] ob = {2f, 6f};
        rig.outside.put(o, ob);
        rig.bodies.put(p, rig.parent(p, 1f, 9f));
        rig.bodies.put(o, rig.parent(o, 3f, 5f));
        rig.bodies.put(gc, rig.leaf(4f));
        withChildren(rig, r -> {
            r.frame(p);
            assert Arrays.equals(r.xs(), new float[] {1f, 2f, 3f, 4f, 5f, 6f, 9f}) : Arrays.toString(r.xs());
            ob[0] = 7f;   // animated
            r.frame(p);
            balanced();
            assert Arrays.equals(r.xs(), new float[] {1f, 7f, 3f, 4f, 5f, 6f, 9f}) : Arrays.toString(r.xs());
            assert r.count(p) == 2 : "parent of an override is live: " + r.count(p);
            assert r.count(gc) == 1 : "the grandchild below the override replays: " + r.count(gc);
        });
    }

    // infos entries untouched for 600 UI frames go; the next lookup recreates them
    static void infoPrunesStaleEntries() {
        java.lang.reflect.Method hashCode;
        try { hashCode = Object.class.getMethod("hashCode"); } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        var caller = new se.krka.kahlua.integration.expose.caller.MethodCaller(hashCode, null, false);
        UiRetain.resetFramesForTest();
        UiRetain.info(caller);
        assert UiRetain.infoCountForTest() == 1;
        for (int i = 0; i < 1300; i++) UiRetain.frameStart();   // the prune runs at frame 1200 (600+600), not at 600
        assert UiRetain.infoCountForTest() == 0;
        UiRetain.info(caller);   // recreated on demand after the prune
        assert UiRetain.infoCountForTest() == 1;
    }

    // records of windows not rendered for 600 UI frames go; fresh ones stay
    static void retainPrunesStaleRecords() {
        Rig rig = new Rig();
        zombie.ui.UIElement p = new zombie.ui.UIElement(), q = new zombie.ui.UIElement();
        rig.bodies.put(p, rig.leaf(1f));
        rig.bodies.put(q, rig.leaf(2f));
        withChildren(rig, r -> {
            UiRetain.resetFramesForTest();
            r.frame(p);
            assert UiRetain.recordCountForTest() == 1;
            for (int i = 0; i < 700; i++) UiRetain.frameStart();
            assert UiRetain.recordCountForTest() == 1;   // 600 frames old is not older than 600
            r.frame(q);
            for (int i = 0; i < 500; i++) UiRetain.frameStart();
            assert UiRetain.recordCountForTest() == 1;
            r.frame(q);   // still the same, fresh record
            assert r.count(q) == 1;
        });
    }

    // a control the render never entered (an override that does not call super.render) makes the parent run stock
    static void retainChildrenUnobservedControlIsLive() {
        Rig rig = new Rig();
        zombie.ui.UIElement p = new zombie.ui.UIElement(), ghost = new zombie.ui.UIElement();
        p.AddChild(ghost);
        rig.bodies.put(p, () -> { rig.draw(1f); rig.draw(2f); });   // draws its own, never renders the control
        withChildren(rig, r -> {
            r.frame(p);
            r.frame(p);
            balanced();
            assert r.count(p) == 2;
        });
    }

    // a child that changes the stencil level on its way makes the parent run stock
    static void retainChildrenUnbalancedStencilIsLive() {
        Rig rig = new Rig();
        zombie.ui.UIElement p = new zombie.ui.UIElement(), c = new zombie.ui.UIElement();
        p.AddChild(c);
        rig.bodies.put(p, rig.parent(p, 1f, 5f));
        rig.bodies.put(c, () -> { rig.draw(2f); UiRetain.setStencilForTest(UiRetain.stencilForTest() + 1); });
        withChildren(rig, r -> {
            UiRetain.setStencilForTest(0);
            r.frame(p);
            UiRetain.setStencilForTest(0);
            r.frame(p);
            balanced();
            assert r.count(p) == 2 && r.count(c) == 1 && UiRetain.stencilForTest() == 1;   // the child itself replays, with its level
            UiRetain.setStencilForTest(0);
        });
    }

    static void retainChildrenSetting() {
        SelfTest.load("enabled=true\nuiRetained=true\n");
        assert !Settings.flag("uiRetainedChildren");
        UiRetain.init();
        assert UiRetain.guard.on && !UiRetain.children;
        SelfTest.load("enabled=true\nuiRetained=true\nuiRetainedChildren=true\n");
        UiRetain.init();
        assert UiRetain.children;
        SelfTest.load("enabled=true\nuiRetainedChildren=true\n");
        UiRetain.init();
        assert !UiRetain.children;   // nothing to refine without uiRetained
        SelfTest.load("enabled=true\nuiRetainCheck=true\nuiRetainedChildren=true\n");
        UiRetain.init();
        assert UiRetain.children;   // the shadow run exercises children too
        SelfTest.load("enabled=false\n");
        UiRetain.init();
        assert !UiRetain.children;
    }
}
