package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.SpriteRenderer;
import zombie.ui.TextManager;
import zombie.ui.UIElement;
import zombie.ui.UIFont;
import zombie.ui.UIManager;

/**
 * UI hooks, one holder per game method; each advice is one call to a public static method here
 * (advice is inlined into the game class, so it may only reach public members).
 */
@On(Threads.Kind.ANY)
public final class UiPatches {
    private UiPatches() {}

    static final Guard tickGuard = new Guard("uiTickStagger");
    private static boolean stockTick, swapped;
    private static Object swappedElement;

    /** UIElement.update entry: a top-level window sees its own staggered tick; its children follow it. */
    public static void onUpdateEnter(Object element) {
        if (!UiTick.on || !tickGuard.on || swapped) return;
        try {
            if (((UIElement) element).getParent() != null) return;
            stockTick = UIManager.doTick;
            swapped = true;
            swappedElement = element;
            UIManager.doTick = UiTick.decide(element, System.currentTimeMillis());
        } catch (Throwable t) { tickGuard.fail(t); }
    }

    /** UIElement.update exit: the game's own tick flag back for everything else that reads it. */
    public static void onUpdateExit(Object element) {
        if (!swapped || element != swappedElement) return;
        try {
            UIManager.doTick = stockTick;
            swapped = false;
            swappedElement = null;
        } catch (Throwable t) { tickGuard.fail(t); }
    }

    // ---- textWidthCache ----

    static final Guard widthGuard = new Guard("textWidthCache");

    /** TextManager.MeasureStringX entry: the cached width, or null to measure. */
    public static Object cachedWidth(Object textManager, Object font, String text) {
        if (!TextWidths.on || !widthGuard.on || text == null || !Threads.main()) return null;
        try {
            Object f = ((TextManager) textManager).getFontFromEnum((UIFont) font);
            return f == null ? null : TextWidths.get(f, text);
        } catch (Throwable t) { widthGuard.fail(t); return null; }
    }

    /** Primitive fast path for MeasureStringX: -1 on miss, >= 0 on hit (zero Integer boxing/unboxing). */
    public static int cachedWidthInt(Object textManager, Object font, String text) {
        if (!TextWidths.on || !widthGuard.on || text == null || !Threads.main()) return -1;
        try {
            Object f = ((TextManager) textManager).getFontFromEnum((UIFont) font);
            return f == null ? -1 : TextWidths.getInt(f, text);
        } catch (Throwable t) { widthGuard.fail(t); return -1; }
    }

    /** Font loads so far: map street labels laid out with older fonts are rebuilt. */
    static volatile int fontsLoaded;
    /** Once isAnyFontLoading() returns false after TextManager.Init, skip walking both ~50-font arrays on every width miss until next Init. */
    private static boolean fontsReady;

    /** TextManager.MeasureStringX exit after a real measurement: keep it, unless a font is still loading. */
    public static void storeWidth(Object textManager, Object font, String text, int width) {
        if (!TextWidths.on || !widthGuard.on || text == null || !Threads.main()) return;
        try {
            TextManager tm = (TextManager) textManager;
            if (!fontsReady) {
                if (tm.isAnyFontLoading()) return;
                fontsReady = true;
            }
            Object f = tm.getFontFromEnum((UIFont) font);
            if (f != null) TextWidths.put(f, text, width);
        } catch (Throwable t) { widthGuard.fail(t); }
    }

    /** TextManager.Init exit: fonts were (re)loaded. */
    public static void onFontsLoaded() { fontsLoaded++; fontsReady = false; TextWidths.clear(); UiRetain.bumpEpoch(); }

    @Patch(className = "zombie.ui.TextManager", methodName = "MeasureStringX")
    @Uses({"ui"})
    @On(Threads.Kind.MAIN)
    public static class MeasureX {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object font, @Patch.Argument(1) String text,
                                    @Patch.Local("w") int w) {
            w = cachedWidthInt(self, font, text);
            return w >= 0;
        }

        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Argument(0) Object font, @Patch.Argument(1) String text,
                                @Patch.Return(readOnly = false) int ret, @Patch.Local("w") int w) {
            if (w >= 0) ret = w;
            else storeWidth(self, font, text, ret);
        }
    }

    @Patch(className = "zombie.ui.TextManager", methodName = "Init")
    @Uses({"ui", "uiRetainCheck", "fontReuse"})
    public static class FontsInit {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Local("s") boolean s) {
            s = FontReuse.unchanged();   // the second initFonts, with nothing changed since the first: keep the fonts
            return s;
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("s") boolean s, @Patch.Thrown Throwable thrown) {
            if (!s) {
                FontReuse.loadedNow(thrown != null);
                onFontsLoaded();
            }
        }
    }

    @Patch(className = "zombie.ui.UIElement", methodName = "update")
    @Uses({"ui"})
    public static class Update {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This zombie.ui.UIElement element) {
            onUpdateEnter(element);
            return skipElementUpdate(element);
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.This Object element) { onUpdateExit(element); }
    }

    // ---- uiTiming ----

    /** UIManager.render entry: one UI frame starts. */
    public static void onUiRenderEnter() {
        if (UiRetain.any) try { UiRetain.frameStart(); } catch (Throwable t) { UiRetain.fail(t); }
        if (!UiTiming.on()) return;
        try { UiTiming.uiEnter(); } catch (Throwable t) { UiTiming.guard.fail(t); }
    }

    /** UIManager.render exit, also when it threw. */
    public static void onUiRenderExit() {
        if (UiRetain.emaBudget) try { UiRetain.frameEnd(); } catch (Throwable t) { UiRetain.fail(t); }
        if (!UiTiming.on()) return;
        try { UiTiming.uiExit(); } catch (Throwable t) { UiTiming.guard.fail(t); }
    }

    /**
     * UIElement.render entry: the element's window starts, or it is nested in one. Timing starts first so a replayed
     * window counts its verification; retain decides next (its re-reads happen before the census frame opens). The
     * answer is Boolean.TRUE when the window was drawn from its record and the stock render must be skipped, else null.
     */
    public static Object onElementRenderEnter(Object element) {
        Object replayed = null;
        if (UiTiming.on()) { try { UiTiming.elementEnter(element, drawCount()); } catch (Throwable t) { UiTiming.guard.fail(t); } }
        if (UiRetain.any) {
            try { if (UiRetain.onRenderEnter((UIElement) element)) replayed = Boolean.TRUE; } catch (Throwable t) { UiRetain.fail(t); }
        }
        if (UiCensus.guard.on) { try { UiCensus.elementEnter(element); } catch (Throwable t) { UiCensus.guard.fail(t); } }
        return replayed;
    }

    /** UIElement.render exit, also when it threw. replayed is what the entry answered. */
    public static void onElementRenderExit(Object element, Object replayed, Throwable thrown) {
        if (replayed == null && UiRetain.any) {
            try { UiRetain.onRenderExit((UIElement) element, thrown != null); } catch (Throwable t) { UiRetain.fail(t); }
        }
        if (UiCensus.guard.on) { try { UiCensus.elementExit(element); } catch (Throwable t) { UiCensus.guard.fail(t); } }
        if (!UiTiming.on()) return;
        try { UiTiming.elementExit(drawCount()); } catch (Throwable t) { UiTiming.guard.fail(t); }
    }

    /** Sprites queued so far in the populating render state, or -1 when unreadable. */
    private static int drawCount() {
        try { return SpriteRenderer.instance.states.getPopulatingActiveState().numSprites; }
        catch (Throwable t) { return -1; }
    }

    // ---- uiCensus, uiRetained ----

    /** MethodCaller.call entry: a Java method called from Lua starts. */
    public static void onJavaCallEnter(Object caller, Object self, Object args) {
        if (UiCensus.active()) {
            try { UiCensus.noteCall(UiCensus.methodName(caller)); } catch (Throwable t) { UiCensus.guard.fail(t); }
        }
        if (UiRetain.noting) { try { UiRetain.noteCall(caller, self, args); } catch (Throwable t) { UiRetain.fail(t); } }
        if (UiRetain.any) try { UiRetain.callTrackEnter(self); } catch (Throwable t) { UiRetain.fail(t); }
        if (LuaBoundary.guard.on) LuaBoundary.count(caller);
        if (LuaZombie.watching()) { try { LuaZombie.javaCall(self, UiCensus.methodName(caller)); } catch (Throwable t) { LuaZombie.rsOn = false; } }
    }

    /** Someone notes what Lua reads from Java right now (the hooks above): every call has to reach MethodCaller.call. */
    static boolean callsWatched() {
        return (UiRetain.noting | UiRetain.any) || LuaZombie.watching() || LuaBoundary.guard.on || UiCensus.active();
    }

    /** MethodCaller.call exit, also when it threw. */
    public static void onJavaCallExit() {
        if (UiRetain.noting) UiRetain.callExit();
        if (UiRetain.any) UiRetain.callTrackExit();
        if (!UiCensus.active()) return;
        try { UiCensus.callExit(); } catch (Throwable t) { UiCensus.guard.fail(t); }
    }

    /** ReturnValues.push entry: a Java answer for Lua. An array is the varargs overload, which pushes each element itself. */
    public static void onJavaAnswer(Object answer) {
        if (UiRetain.noting) { try { UiRetain.noteAnswer(answer); } catch (Throwable t) { UiRetain.fail(t); } }
        if (UiRetain.any) try { UiRetain.callTrackAnswer(); } catch (Throwable t) { UiRetain.fail(t); }
        if (!UiCensus.active() || answer instanceof Object[]) return;
        try { UiCensus.noteRead(UiCensus.currentCall(), answer); } catch (Throwable t) { UiCensus.guard.fail(t); }
    }

    /** OsLib.call and RandomLib.call entry: the render reads the clock or random numbers. */
    public static void onVolatileCall() {
        if (UiRetain.noting) { try { UiRetain.noteVolatile(); } catch (Throwable t) { UiRetain.fail(t); } }
        if (!UiCensus.active()) return;
        try { UiCensus.noteVolatile(); } catch (Throwable t) { UiCensus.guard.fail(t); }
    }

    /** UIElement.DrawItemIcon entry. */
    public static void onItemIcon(Object item) {
        if (UiRetain.noting) { try { UiRetain.noteItemIcon(item); } catch (Throwable t) { UiRetain.fail(t); } }
        if (!UiCensus.active()) return;
        try { UiCensus.noteItemIcon(); } catch (Throwable t) { UiCensus.guard.fail(t); }
    }

    /** ExceptionLogger.logException entry: Lua (or a Java call from it) logged an error. */
    public static void onLuaError() {
        if (UiRetain.noting) { try { UiRetain.noteError(); } catch (Throwable t) { UiRetain.fail(t); } }
    }

    /** A fact every kept picture depends on changed (texture destroyed or reloaded, UI FBO option). */
    public static void onEpochEvent() {
        if (UiRetain.any) UiRetain.bumpEpoch();
    }

    /** UIManager.resize exit (every frame; only a size change counts). */
    public static void onResize() { UiRetain.onResize(); }

    @Patch(className = "se.krka.kahlua.integration.expose.ReturnValues", methodName = "push")
    @Uses({"uiCensus", "ui", "uiRetainCheck"})
    @On(Threads.Kind.MAIN)
    public static class JavaAnswer {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object answer) { onJavaAnswer(answer); }
    }

    @Patch(className = "se.krka.kahlua.stdlib.OsLib", methodName = "call")
    @Uses({"uiCensus", "ui", "uiRetainCheck"})
    @On(Threads.Kind.MAIN)
    public static class OsCall {
        @Patch.OnEnter
        public static void enter() { onVolatileCall(); }
    }

    @Patch(className = "se.krka.kahlua.stdlib.RandomLib", methodName = "call")
    @Uses({"uiCensus", "ui", "uiRetainCheck"})
    @On(Threads.Kind.MAIN)
    public static class RandomCall {
        @Patch.OnEnter
        public static void enter() { onVolatileCall(); }
    }

    @Patch(className = "zombie.ui.UIElement", methodName = "DrawItemIcon")
    @Uses({"uiCensus", "ui", "uiRetainCheck"})
    @On(Threads.Kind.MAIN)
    public static class ItemIcon {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object item) { onItemIcon(item); }
    }

    @Patch(className = "zombie.ui.UIManager", methodName = "render")
    @Uses({"uiTiming", "ui", "uiRetainCheck", "hordePanels", "hordePanelsCalm", "hordePerf", "spikeSpans"})
    @On(Threads.Kind.MAIN)
    public static class UiRender {
        @Patch.OnEnter
        public static void enter() { pzbutter.horde.HordeHooks.uiStart(); onUiRenderEnter(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onUiRenderExit(); }
    }

    @Patch(className = "zombie.ui.UIElement", methodName = "render")
    @Uses({"uiTiming", "uiCensus", "ui", "uiRetainCheck", "spikeSpans"})
    @On(Threads.Kind.MAIN)
    public static class ElementRender {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object element, @Patch.Local("r") Object r) {
            r = onElementRenderEnter(element);
            return r != null;
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.This Object element, @Patch.Local("r") Object r, @Patch.Thrown Throwable thrown) {
            onElementRenderExit(element, r, thrown);
        }
    }

    @Patch(className = "zombie.core.logger.ExceptionLogger", methodName = "logException")
    @Uses({"ui", "uiRetainCheck"})
    @On(Threads.Kind.MAIN)
    public static class LuaError {
        @Patch.OnEnter
        public static void enter() { onLuaError(); }
    }

    @Patch(className = "zombie.ui.UIManager", methodName = "resize")
    @Uses({"ui", "uiRetainCheck"})
    public static class Resize {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onResize(); }
    }

    @Patch(className = "zombie.core.textures.Texture", methodName = "destroy")
    @Uses({"ui", "uiRetainCheck"})
    public static class TexDestroy {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onEpochEvent(); }
    }

    @Patch(className = "zombie.core.textures.Texture", methodName = "reload")
    @Uses({"ui", "uiRetainCheck"})
    public static class TexReload {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onEpochEvent(); }
    }

    @Patch(className = "zombie.core.Core", methodName = "setOptionUIFBO")
    @Uses({"ui", "uiRetainCheck"})
    public static class OptionFbo {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onEpochEvent(); }
    }

    // ---- translatorPlainText: a %-free translation with no arguments skips the formatter ----

    public static final Guard plainGuard = Guard.auto("translatorPlainText");

    /** True when String.formatted would return s unchanged (no percent, no arguments). */
    @Guarded(value = "plainGuard", orElse = "false")
    public static boolean plain(String text, Object[] args) {
        if (!plainGuard.on) return false;
        return text != null && args != null && args.length == 0 && text.indexOf('%') < 0;
    }

    @Patch(className = "zombie.core.Translator", methodName = "reportMissingArgumentsFromPastAbuse")
    @Uses({"ui"})
    public static class PlainText {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(1) String text, @Patch.Argument(2) Object[] args, @Patch.Local("r") Object r) {
            if (!plainGuard.on) return false;
            try {
                if (!plain(text, args)) return false;
                r = text;
                return true;
            } catch (Throwable t) {
                plainGuard.fail(t);
                return false;
            }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) String ret, @Patch.Local("r") Object r) {
            if (r != null) ret = (String) r;
        }
    }

    // ---- uiElementUpdateSkip: update() returns early for an element that is not visible and has no children ----

    public static final Guard skipGuard = Guard.auto("uiElementUpdateSkip");

    @Guarded(value = "skipGuard", orElse = "false")
    public static boolean skipElementUpdate(zombie.ui.UIElement e) {
        if (!skipGuard.on) return false;
        return !e.visible && e.getControls().isEmpty();
    }

}