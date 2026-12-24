package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.ArrayList;
import java.util.Arrays;
import pzbutter.Guard;
import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;
import zombie.Lua.Event;
import zombie.Lua.LuaManager;
import zombie.core.logger.ExceptionLogger;

/**
 * The replacement of Event.trigger. For OnZombieUpdate and OnCharacterCollide the handler's own early exit runs in Java before the
 * call; an unknown handler is always called. The empty-callbacks events answer false without the game's loop. The PerfModule's
 * tick/cloth/loot/eyes/scan bits are not ported; the blood flush keeps its OnTick.
 */
public final class Events {
    private Events() {}

    public static final Guard guard = new Guard("hordePerf");

    static final class Slot { LuaClosure[] c = new LuaClosure[0]; Filter[] f = new Filter[0]; }

    static final Slot ZU = new Slot(), CC = new Slot(), CU = new Slot();

    /** null - not our case (the game's own body answers); TRUE/FALSE - handled, the stock answer. */
    /** The holder's entry: perfOn checked and every Throwable caught here, so the inlined advice touches only public members. */
    public static Boolean stock(Object event, Object env, Object caller, Object args) {
        try {
            if (!Sched.perfOn && !mods()) return null;
            return trigger((zombie.Lua.Event) event,
                env instanceof se.krka.kahlua.vm.KahluaTable t ? t : null,
                caller instanceof se.krka.kahlua.integration.LuaCaller lc ? lc : null,
                args instanceof Object[] a ? a : null);
        } catch (Throwable t) { guard.fail(t); return null; }
    }

    public static Boolean trigger(Event e, KahluaTable env, LuaCaller caller, Object[] a) {
        boolean on = Sched.perfOn;
        if ((Blood.waiting > 0 || Blood.drawn > 0) && "OnTick".equals(e.name)) try { Blood.flush(!pzbutter.Settings.flag("hordeBlood")); } catch (Throwable t) { Blood.clear(); guard.fail(t); }
        if (pzbutter.SoundCue.marker != null && "OnZombieUpdate".equals(e.name)) pzbutter.SoundCue.zombie(caller, a);
        if (!on && !(mods() && "OnZombieUpdate".equals(e.name))) return null;
        ArrayList<LuaClosure> cb = e.callbacks;
        if (cb.isEmpty()) return Boolean.FALSE;   // nothing to call, the stock answer
        // pz-luajit runs all handlers in one native call; whether one by one with the filters is faster there is measured by LuaSplit.
        if (pzbutter.LuaSplit.ljActive) return null;
        if (slot(e, a) == null) return null;
        each(e, caller, a);
        return Boolean.TRUE;
    }

    private static Slot slot(Event e, Object[] a) {
        return a == null ? null : a.length == 1 ? ("OnZombieUpdate".equals(e.name) ? ZU : "OnClothingUpdated".equals(e.name) ? CU : null)
            : a.length == 2 && "OnCharacterCollide".equals(e.name) ? CC : null;
    }

    /** Event.trigger's loop: every handler in order, one by one, except those whose filter says they would do nothing. */
    public static void each(Event e, LuaCaller caller, Object[] a) {
        boolean on = Sched.perfOn;
        ArrayList<LuaClosure> cb = e.callbacks;
        Slot s = on || mods() ? slot(e, a) : null;
        Object p0 = s == null ? null : a[0], p1 = s == CC ? a[1] : null;
        for (int n = 0; n < cb.size(); n++) {
            LuaClosure c = cb.get(n);
            if (c == pzbutter.SoundCue.marker) continue;   // does nothing; it keeps the event alive
            if (s != null) {
                Filter f = s.c.length > n && s.c[n] == c ? s.f[n] : bind(s, n, c);
                boolean need = true;
                if (f != null && (on || f.exact)) try { need = f.need(p0, p1); } catch (Throwable t) { guard.fail(t); }
                if (!need) { filtered++; continue; }
            }
            called++;
            call(caller, c, a);
            if (n >= cb.size() || cb.get(n) != c) { if (!cb.contains(c)) n--; }
        }
    }

    /** True when callback c at index n of event e has an active filter (used by LuaSplit hybrid run partitioning). */
    public static boolean hasFilter(Event e, int n, LuaClosure c) {
        if (!mods() || !"OnZombieUpdate".equals(e.name)) return false;
        Filter f = ZU.c.length > n && ZU.c[n] == c ? ZU.f[n] : bind(ZU, n, c);
        return f != null && f.exact;
    }

    /** Calls a single ruled/filtered handler inside LuaSplit's hybrid dispatch, applying Events' Java filter first. */
    public static void callFiltered(Event e, LuaClosure c, LuaCaller caller, Object[] a) {
        if (c == pzbutter.SoundCue.marker) return;
        boolean on = Sched.perfOn;
        Slot s = on || mods() ? slot(e, a) : null;
        if (s != null) {
            Filter f = null;
            for (int i = 0; i < s.c.length; i++) if (s.c[i] == c) { f = s.f[i]; break; }
            if (f != null && (on || f.exact)) {
                boolean need = true;
                try { need = f.need(a[0], s == CC ? a[1] : null); } catch (Throwable t) { guard.fail(t); }
                if (!need) { filtered++; return; }
            }
        }
        called++;
        call(caller, c, a);
    }

    /** pz-luajit: a handler of this event has a filter that may be used. */
    public static boolean filtered(Event e) {
        if (!mods() || !"OnZombieUpdate".equals(e.name)) return false;
        for (int n = 0; n < e.callbacks.size(); n++) {
            LuaClosure c = e.callbacks.get(n);
            Filter f = ZU.c.length > n && ZU.c[n] == c ? ZU.f[n] : bind(ZU, n, c);
            if (f != null && f.exact) return true;
        }
        return false;
    }

    private static Boolean modOn;
    /** modEventFilters: the exact mod filters on OnZombieUpdate, without the horde switches. */
    static boolean mods() {
        Boolean m = modOn;
        if (m == null) modOn = m = pzbutter.Settings.flag("modEventFilters");
        return m;
    }

    static void call(LuaCaller caller, LuaClosure c, Object[] a) {
        try { caller.protectedCallVoid(LuaManager.thread, c, a); } catch (Exception x) { ExceptionLogger.logException(x); }
    }

    static Filter bind(Slot s, int n, LuaClosure c) {
        if (s.c.length <= n) { s.c = Arrays.copyOf(s.c, n + 8); s.f = Arrays.copyOf(s.f, n + 8); }
        Filter f = null; String h = "?";
        try {
            // pz-luajit's functions carry no Kahlua bytecode to fingerprint: the mod's file and the function's line name them instead
            h = pzbutter.LuajitCoord.active() ? Known.byFile(c.prototype) : Long.toHexString(hash(c.prototype));
            f = Filter.make(h, c);
        } catch (Throwable t) { guard.fail(t); }
        s.c[n] = c; s.f[n] = f;
        pzbutter.Log.say("horde perf: " + src(c) + " " + h + (f == null ? " - no filter" : " - filter " + f.name));
        return f;
    }

    static String src(LuaClosure c) {
        Prototype p = c.prototype;
        String o = String.valueOf(pzbutter.GameCompat.fullName(p));
        return (pzbutter.GameCompat.modId(p) == null ? "" : pzbutter.GameCompat.modId(p) + " ") + o.substring(o.replace('\\', '/').lastIndexOf('/') + 1) + ":" + (p.lines == null || p.lines.length == 0 ? 0 : p.lines[0]);
    }

    /** The body's fingerprint: code, constants, nested functions. No paths or line numbers. */
    public static long hash(Prototype p) {
        if (p == null || p.code == null) return 0L;
        long h = 1125899906842597L;
        for (int x : p.code) h = h * 31 + x;
        if (p.constants != null) for (Object k : p.constants) h = h * 31 + (k == null ? 7 : k.hashCode());
        h = h * 31 + p.numUpvalues; h = h * 31 + p.numParams;
        if (p.prototypes != null) for (Prototype q : p.prototypes) h = h * 31 + hash(q);
        return h;
    }

    public static long filtered, called;
}
