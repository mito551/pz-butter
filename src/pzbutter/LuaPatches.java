package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.ArrayList;

import me.zed_0xff.zombie_buddy.Patch;
import se.krka.kahlua.integration.expose.MethodArguments;
import se.krka.kahlua.j2se.KahluaTableImpl;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.LuaCallFrame;
import se.krka.kahlua.vm.LuaClosure;
import zombie.core.Core;

/**
 * Lua-side hooks, one holder per game method; each advice is one call to a public static method here
 * (advice is inlined into the game class, so it may only reach public members).
 */
@On(Threads.Kind.ANY)
public final class LuaPatches {
    private LuaPatches() {}

    // devLuaTickSplit: what luaTick's per-call hook costs (calls through it and nanoseconds in it), on the "work:" line at exit
    private static final boolean TICK_DEV = Settings.flag("devLuaTickSplit");
    private static final java.util.concurrent.atomic.LongAdder TICK_CALLS = Work.counter("devLuaTickHookCalls"), TICK_NS = Work.counter("devLuaTickHookNs");

    // devLuaZombieSplit: the cost of luaZombieLod's per-call gate against the calls it skips (diagnostic, changes nothing); read as "work:" at exit
    private static final boolean GATE_DEV = Settings.flag("devLuaZombieSplit");
    private static final java.util.concurrent.atomic.LongAdder GATE_CALLS = Work.counter("devLuaZombieGateCalls"), GATE_NS = Work.counter("devLuaZombieGateNs"),
        GATE_SKIPPED = Work.counter("devLuaZombieGateSkipped");

    /** Event.trigger entry / exit (main thread): which event the handlers below belong to. */
    public static void onTriggerEnter(Object event) {
        try { LuaSplit.push(); } catch (Throwable t) { LuaSplit.guard.fail(t); }
        try { LuaBudget.eventEnter(event); } catch (Throwable t) { LuaBudget.guard.fail(t); }
        if (LuaTiming.on()) try { LuaTiming.eventEnter(event); } catch (Throwable t) { LuaTiming.guard.fail(t); }
        if (LuaTick.guard.on) try { LuaTick.eventEnter(event); } catch (Throwable t) { LuaTick.guard.fail(t); }
        if (LuaZombie.on) try { LuaZombie.eventEnter(event); } catch (Throwable t) { LuaZombie.on = false; }
    }

    /** pz-luajit: the handlers one by one where that is the faster way (LuaSplit); null leaves the event alone. */
    public static Boolean split(Object event, Object caller, Object args) {
        try {
            return LuaSplit.enter(event instanceof zombie.Lua.Event e ? e : null,
                caller instanceof se.krka.kahlua.integration.LuaCaller c ? c : null, args instanceof Object[] a ? a : null);
        } catch (Throwable t) { LuaSplit.guard.fail(t); return null; }   // before any handler ran: enter keeps what a handler throws
    }

    public static void onTriggerExit() {
        LuaSplit.pop();
        LuaBudget.eventExit();
        if (LuaTiming.on()) LuaTiming.eventExit();
        if (LuaTick.guard.on) try { LuaTick.eventExit(); } catch (Throwable t) { LuaTick.guard.fail(t); }
        if (LuaZombie.on) try { LuaZombie.eventExit(); } catch (Throwable t) { LuaZombie.on = false; }
    }

    /** LuaCaller.protectedCallVoid entry (all overloads): true skips the call. a2 is the third argument. */
    public static boolean onCall(Object fn, Object a2) {
        boolean skip = false;
        try {
            if (KahluaRuntime.skipEmpty && fn instanceof LuaClosure c && KahluaRuntime.isEmpty(c.prototype)) skip = true;
            else if (a2 instanceof Object[] args) skip = DamnGate.skip(fn, args) || LuaBudget.shouldSkip(fn, args);
        } catch (Throwable t) { LuaTiming.guard.fail(t); }
        if (LuaZombie.on) LuaZombie.callEnter();
        if (!skip && LuaZombie.on) try {
            long g0 = GATE_DEV ? System.nanoTime() : 0;
            skip = a2 instanceof Object[] za && LuaZombie.skip(fn, za);
            if (GATE_DEV) { GATE_CALLS.increment(); GATE_NS.add(System.nanoTime() - g0); if (skip) GATE_SKIPPED.increment(); }
        } catch (Throwable t) { LuaZombie.on = false; }
        if (LuaTick.guard.on) try {
            long h0 = TICK_DEV ? System.nanoTime() : 0;
            skip |= LuaTick.callEnter(fn, skip);
            if (TICK_DEV) { TICK_CALLS.increment(); TICK_NS.add(System.nanoTime() - h0); }
        } catch (Throwable t) { LuaTick.guard.fail(t); }
        if (LuaTiming.on()) try { LuaTiming.callEnter(fn, skip); } catch (Throwable t) { LuaTiming.guard.fail(t); }
        return skip;
    }

    /** LuaCaller.protectedCallVoid exit (always runs, also after a skip). */
    public static void onCallExit() {
        if (LuaZombie.on || LuaZombie.scaling()) try { LuaZombie.callExit(); } catch (Throwable t) { LuaZombie.on = false; }
        if (LuaTick.guard.on || LuaTick.scaling()) try { LuaTick.callExit(); } catch (Throwable t) { LuaTick.guard.fail(t); }
        if (!LuaTiming.on()) return;
        try { LuaTiming.callExit(); } catch (Throwable t) { LuaTiming.guard.fail(t); }
    }

    /** LuaCaller.pcallvoid entry (all overloads): true skips an empty function. */
    public static boolean onPcall(Object fn) {
        try { return KahluaRuntime.skipEmpty && fn instanceof LuaClosure c && KahluaRuntime.isEmpty(c.prototype); }
        catch (Throwable t) { return false; }
    }

    // ---- luaInternConstants ----

    /** The Kahlua compiler's load methods exit: intern the new chunk's string constants. */
    public static void onCompiled(Object closure) {
        LuaBake.collect(closure);
        if (KahluaRuntime.internConstants) {
            try { if (closure instanceof LuaClosure c) KahluaRuntime.internConstants(c.prototype); }
            catch (Throwable t) { /* interning is an optimisation only */ }
        }
    }

    /** rawget's answer: a table read counts for the open UI element (uiCensus, uiRetained). */
    public static void onRawgetAnswer(Object table, Object key, Object value) {
        if (UiRetain.noting) { try { UiRetain.noteRead(table, key, value); } catch (Throwable t) { UiRetain.fail(t); } }
        if (!UiCensus.active()) return;
        try { UiCensus.noteRead(key, value); } catch (Throwable t) { UiCensus.guard.fail(t); }
    }

    /** KahluaTableImpl.iterator entry: iterating a table makes the open UI element live (uiCensus). */
    public static void onIterate() {
        if (UiRetain.noting) { try { UiRetain.noteVolatile(); } catch (Throwable t) { UiRetain.fail(t); } }
        if (!UiCensus.active()) return;
        try { UiCensus.noteIterate(); } catch (Throwable t) { UiCensus.guard.fail(t); }
    }

    /** rawget(Object) only: strictMatch keeps the advice off rawget(int), where it would bind a boxed key (OWN 7.4). */
    @Patch(className = "se.krka.kahlua.j2se.KahluaTableImpl", methodName = "rawget", strictMatch = true)
    @Uses({"luaEngine", "uiCensus", "ui", "uiRetainCheck"})
    @On(Threads.Kind.MAIN)
    public static class Rawget {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.This Object self, @Patch.Argument(0) Object key, @Patch.Return Object ret) {
            onRawgetAnswer(self, key, ret);
        }
    }

    /** KahluaTableImpl.rawset entry (rawset(int, Object) ends here too): a write by the open UI window (uiRetained). */
    public static void onRawset(Object table, Object key, Object value) {
        if (!UiRetain.noting) return;
        try { UiRetain.noteWrite(table, key, value); } catch (Throwable t) { UiRetain.fail(t); }
    }

    @Patch(className = "se.krka.kahlua.j2se.KahluaTableImpl", methodName = "rawset")
    @Uses({"ui", "uiRetainCheck"})
    @On(Threads.Kind.MAIN)
    public static class Rawset {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Argument(0) Object key, @Patch.Argument(1) Object value) {
            onRawset(self, key, value);
        }
    }

    @Patch(className = "se.krka.kahlua.j2se.KahluaTableImpl", methodName = "iterator")
    @Uses({"uiCensus", "ui", "uiRetainCheck"})
    @On(Threads.Kind.MAIN)
    public static class Iterate {
        @Patch.OnEnter
        public static void enter() { onIterate(); }
    }

    @Patch(className = "se.krka.kahlua.luaj.compiler.LuaCompiler", methodName = "loadis")
    @Uses({"luaEngine"})
    public static class LoadStream {
        @Patch.OnExit
        public static void exit(@Patch.Return Object closure) { onCompiled(closure); }
    }

    @Patch(className = "se.krka.kahlua.luaj.compiler.LuaCompiler", methodName = "loadstring")
    @Uses({"luaEngine"})
    public static class LoadString {
        @Patch.OnExit
        public static void exit(@Patch.Return Object closure) { onCompiled(closure); }
    }

    // ---- the PZButter global for pz-butter's own Lua ----

    static volatile boolean uiLuaFast, modOptionsFast;

    /** PZButter.smooth: one boolean per Butter Smooth Mods target (Targets), read by each module when its file loads. */
    static KahluaTableImpl smoothTable() {
        KahluaTableImpl smooth = new KahluaTableImpl(new java.util.HashMap<>());
        for (Targets.Target x : Targets.Target.values()) smooth.rawset(Targets.luaKey(x), Targets.enabled(x));
        return smooth;
    }

    /** LuaManager.LoadDirBase entry (the Lua environment exists, the Lua files are about to load). */
    public static void onLuaLoad() {
        Targets.recompute();   // a Lua load can follow a change of the mod list
        try {
            // the game runs LoadDirBase more than once per session in the same Lua env: keep the table, so what the
            // first load put in it (PZButter.Census, PZButter.Ki5) survives; a new table made Ki5.lua see no Census
            Object old = zombie.Lua.LuaManager.env.rawget("PZButter");
            KahluaTableImpl t = old instanceof KahluaTableImpl k ? k : new KahluaTableImpl(new java.util.HashMap<>());
            t.rawset("uiLuaFast", uiLuaFast);
            t.rawset("modOptionsFast", modOptionsFast);
            t.rawset("containerSendGuard", Settings.flag("containerSendGuard"));
            t.rawset("handlerCensus", Settings.flag("handlerCensus"));
            t.rawset("ki5EveryStart", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) { ThirdPartyPatches.beginEvery(); return 0; }
            });
            t.rawset("ki5EveryStop", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) { ThirdPartyPatches.endEvery(); return 0; }
            });
            t.rawset("ki5Flush", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) { ThirdPartyPatches.flush(); return 0; }
            });
            // the options page's read and write (Plan 19 Task 6); setting(key) -> boolean, setFromUi(key, "true"/"false") -> boolean
            t.rawset("setting", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) {
                    Object key = n > 0 ? frame.get(0) : null;
                    String v = Settings.uiBoolean(key instanceof String s ? s : null);
                    frame.push(Boolean.parseBoolean(v == null ? "false" : v));
                    return 1;
                }
            });
            // the stock value of a boolean key (what a fresh file holds), for the options page's tooltips
            t.rawset("settingDefault", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) {
                    Object key = n > 0 ? frame.get(0) : null;
                    frame.push(Settings.uiDefaultBool(key instanceof String s ? s : null));
                    return 1;
                }
            });
            t.rawset("setFromUi", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) {
                    Object key = n > 0 ? frame.get(0) : null;
                    Object value = n > 1 ? frame.get(1) : null;
                    String r = Settings.setFromUi(key instanceof String s ? s : null,
                        value instanceof String s ? s : String.valueOf(value));
                    if (key instanceof String s) JvmJson.afterUiWrite(s);
                    frame.push(Boolean.parseBoolean(r));
                    return 1;
                }
            });
            // number and mode keys for the options page: settingValue(key) -> text, settingRange(key) -> min, max,
            // settingChoices(key) -> "off,on,auto", setValueFromUi(key, text) -> the stored text
            t.rawset("settingValue", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) {
                    Object key = n > 0 ? frame.get(0) : null;
                    frame.push(Settings.uiValue(key instanceof String s ? s : null));
                    return 1;
                }
            });
            // the options page's rows, one per line: sections, group switches, visible trade-offs
            t.rawset("settingRows", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) {
                    frame.push(Settings.uiRows());
                    return 1;
                }
            });
            t.rawset("settingRange", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) {
                    Object key = n > 0 ? frame.get(0) : null;
                    int[] r = Settings.uiRange(key instanceof String s ? s : null);
                    if (r == null) { frame.push(null); return 1; }
                    frame.push(Double.valueOf(r[0]));
                    frame.push(Double.valueOf(r[1]));
                    return 2;
                }
            });
            // the stock value of a number or mode key as text, for the page's tooltips
            t.rawset("settingDefaultText", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) {
                    Object key = n > 0 ? frame.get(0) : null;
                    frame.push(Settings.uiDefault(key instanceof String s ? s : null));
                    return 1;
                }
            });
            t.rawset("settingChoices", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) {
                    Object key = n > 0 ? frame.get(0) : null;
                    frame.push(Settings.uiChoices(key instanceof String s ? s : null));
                    return 1;
                }
            });
            t.rawset("setValueFromUi", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) {
                    Object key = n > 0 ? frame.get(0) : null;
                    Object value = n > 1 ? frame.get(1) : null;
                    frame.push(Settings.setValueFromUi(key instanceof String s ? s : null, value instanceof String s ? s : String.valueOf(value)));
                    if (key instanceof String s && s.startsWith("chunkHandoff")) ChunkPacer.init();   // applies without a restart
                    return 1;
                }
            });
            t.rawset("gpuOverTarget", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) { frame.push(Boolean.valueOf(GpuTimer.OVER.overTarget)); return 1; }
            });
            t.rawset("windSwayAutoTreeDetail", Settings.flag("windSwayAutoTreeDetail"));
            t.rawset("smooth", smoothTable());
            // KP-2: findCallback(eventName, fileSuffix) -> closure|nil, sha256hex|nil
            t.rawset("findCallback", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) {
                    try {
                        Object ev = n > 0 ? frame.get(0) : null;
                        Object suffix = n > 1 ? frame.get(1) : null;
                        if (!(ev instanceof String) || !(suffix instanceof String)) { frame.push(null); frame.push(null); return 2; }
                        se.krka.kahlua.vm.LuaClosure c = Callbacks.find((String) ev, (String) suffix);
                        frame.push(c);
                        frame.push(c == null ? null : Callbacks.sha256(GameCompat.fullName(c.prototype)));
                        return 2;
                    } catch (Throwable x) { frame.push(null); frame.push(null); return 2; }
                }
            });
            // KP-5: DamnLib's Tier B — feed the spawn index and bind damnlib's LoadGridsquare handler
            t.rawset("damnClear", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) {
                    try { DamnGate.clear(); } catch (Throwable x) { }
                    return 0;
                }
            });
            t.rawset("damnAdd", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) {
                    try {
                        Object a = n > 0 ? frame.get(0) : null;
                        Object b = n > 1 ? frame.get(1) : null;
                        if (a instanceof Number xa && b instanceof Number yb) DamnGate.add(xa.intValue(), yb.intValue());
                    } catch (Throwable x) { }
                    return 0;
                }
            });
            t.rawset("damnBind", new JavaFunction() {
                public int call(LuaCallFrame frame, int n) {
                    try {
                        se.krka.kahlua.vm.LuaClosure c = Callbacks.find("LoadGridsquare", "damn_spawns.lua");
                        if (c == null) { frame.push(false); frame.push("no handler"); return 2; }
                        String sha = Callbacks.sha256(GameCompat.fullName(c.prototype));
                        boolean known = DamnGate.KNOWN_SHA.equals(sha);
                        if (!known && !DamnGate.sameShape(c.prototype.constants, c.prototype.code.length)) { frame.push(false); frame.push("unknown file " + sha); return 2; }
                        DamnGate.bind(c);
                        if (!known) Log.say("damnGate: following an updated DAMN_Spawns.lua (sha " + sha + ")");
                        frame.push(true); frame.push("bound");
                        return 2;
                    } catch (Throwable x) { frame.push(false); frame.push("error"); return 2; }
                }
            });
            zombie.Lua.LuaManager.env.rawset("PZButter", t);
            LuaGlobals.install(zombie.Lua.LuaManager.env);   // before any Lua file runs; each global is replaced only while it is the stock invoker
        } catch (Throwable x) { Log.say("Lua settings table not set: " + x); }
    }

    /** ZomboidFileSystem.loadMods, both overloads (the dedicated server calls the List one): the mod list is final at exit. */
    @Patch(className = "zombie.ZomboidFileSystem", methodName = "loadMods")
    @Uses({"mod:PZButter_Mods.list"})   // read-only OnExit: an overlap must not switch the modules off, so nothing reads this key
    public static class LoadMods {
        @Patch.OnExit
        public static void exit() { Targets.onLoadMods(); }
    }

    @Patch(className = "zombie.Lua.LuaManager", methodName = "LoadDirBase")
    @Uses({"ui", "luaEngine", "containerSendGuard", "handlerCensus", "luaBudget", "luaTickHz", "uiCensus", "windSwayAutoTreeDetail"})
    public static class LuaLoad {
        @Patch.OnEnter
        public static void enter() { onLuaLoad(); }
    }

    @Patch(className = "zombie.Lua.Event", methodName = "trigger")
    @Uses({"luaBudget", "luaMinuteSpread", "luaTiming", "luaAdvise", "hordeBlood", "hordePerf", "spikeSpans", "modEventFilters", "luajitCoord"})
    @On(Threads.Kind.MAIN)
    public static class Trigger {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object event, @Patch.Argument(0) Object env, @Patch.Argument(1) Object caller,
                                    @Patch.Argument(2) Object args, @Patch.Local("r") Boolean r) {
            onTriggerEnter(event);
            // the horde event filters (pz-horde Events): one hook, both behaviors (Ruling T7); the shim gates and catches,
            // so the inlined advice touches only public members
            Boolean done = pzbutter.horde.Events.stock(event, env, caller, args);
            if (done != null) { r = done; return true; }
            if (MinuteSpread.take(event)) { r = true; return true; }
            done = split(event, caller, args);
            if (done != null) { r = done; return true; }
            return false;   // the stock body runs, the budget's timing keeps counting
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.Local("r") Boolean r) {
            if (r != null) ret = r.booleanValue();
            onTriggerExit();
        }
    }

    // ---- luaWorkerGate: the Lua token (Task 3) ----

    /**
     * Entry of every gated Lua entry point: true when this call took the Lua token (the exit must release it).
     * kt is the call's KahluaThread, or null for the static entries (they use LuaManager.thread).
     */
    @Guarded(value = "LuaGate.guard", orElse = "false", check = true)
    public static boolean gateEnter(Object kt) {
        return LuaGate.enter(kt instanceof se.krka.kahlua.vm.KahluaThread k ? k : zombie.Lua.LuaManager.thread);
    }

    /**
     * Entry of LuaEventManager.triggerEvent: stock queues an event raised off the owner thread (safe), so a non-worker caller is never a
     * stray here and LuaManager is not read for it; only a frame worker takes the token (research Surprise 1).
     */
    public static boolean gateEnterEvent() {
        if (!LuaGate.guard.on || UpdateBatch.capturing()) return false;   // a captured event is replayed on the game thread: no token
        try { return Thread.currentThread() instanceof LuaGate.Worker && LuaGate.enter(zombie.Lua.LuaManager.thread); }
        catch (Throwable t) { LuaGate.guard.fail(t); return false; }
    }

    /** Releases one hold taken by gateEnter; never checks the key (a hold taken before a switch-off is still released). */
    @Guarded("LuaGate.guard")
    public static void gateExit() {
        LuaGate.exit();
    }

    /** GameWindow.frameStep entry (game thread): claim the token, hand it to stray waiters. */
    public static void onFrameYield() {
        if (LuaGate.guard.on) try { LuaGate.frameYield(); FrameBatch.frameTick(); } catch (Throwable t) { LuaGate.guard.fail(t); }
    }

    // every overload: (thread, fn, arg) ... (thread, fn, Object[]); the third argument is typed Object for all
    @Patch(className = "se.krka.kahlua.integration.LuaCaller", methodName = "protectedCallVoid")
    @Uses({"luaBudget", "luaEngine", "luaTiming", "luaAdvise", "mod:PZButter_Mods.damnlib", "luaTimingTop", "spikeSpans"})
    @On(Threads.Kind.MAIN)
    public static class Call {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object kt, @Patch.Argument(1) Object fn, @Patch.Argument(2) Object a2,
                                    @Patch.Local("g") boolean g) {
            g = gateEnter(kt);
            return onCall(fn, a2);
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("g") boolean g) {
            onCallExit();
            if (g) gateExit();
        }
    }

    @Patch(className = "se.krka.kahlua.integration.LuaCaller", methodName = "pcallvoid")
    @Uses({"luaEngine"})
    public static class Pcall {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object kt, @Patch.Argument(1) Object fn, @Patch.Local("g") boolean g) {
            g = gateEnter(kt);
            return onPcall(fn);
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("g") boolean g) { if (g) gateExit(); }
    }

    // the other LuaCaller names and the two static entries: gate only, bound to Object so every overload matches
    @Patch(className = "se.krka.kahlua.integration.LuaCaller", methodName = "pcallBoolean")
    @Uses({"luaEngine"})
    public static class PcallBoolean {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object kt, @Patch.Local("g") boolean g) { g = gateEnter(kt); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("g") boolean g) { if (g) gateExit(); }
    }

    @Patch(className = "se.krka.kahlua.integration.LuaCaller", methodName = "pcall")
    @Uses({"luaEngine"})
    public static class PcallReturn {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object kt, @Patch.Local("g") boolean g) { g = gateEnter(kt); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("g") boolean g) { if (g) gateExit(); }
    }

    @Patch(className = "se.krka.kahlua.integration.LuaCaller", methodName = "protectedCallBoolean")
    @Uses({"luaEngine"})
    public static class ProtectedBoolean {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object kt, @Patch.Local("g") boolean g) { g = gateEnter(kt); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("g") boolean g) { if (g) gateExit(); }
    }

    @Patch(className = "se.krka.kahlua.integration.LuaCaller", methodName = "protectedCall")
    @Uses({"luaEngine"})
    public static class ProtectedCall {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object kt, @Patch.Local("g") boolean g) { g = gateEnter(kt); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("g") boolean g) { if (g) gateExit(); }
    }

    @Patch(className = "zombie.Lua.LuaEventManager", methodName = "triggerEvent")
    @Uses({"luaEngine", "streaming", "lootDefer", "serverLuaSample", "serverTickLog", "spikeContext", "squareDeferTiming"})
    public static class TriggerEvent {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) String event, @Patch.Local("g") boolean g) {
            ServerTick.luaEnter();
            SpikeContext.noteEvent(event);
            SquareDefer.onEvent1(event);
            LootDefer.onEvent(event);
            g = gateEnterEvent();
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("g") boolean g) { if (g) gateExit(); ServerTick.luaExit(); }
    }

    @Patch(className = "zombie.Lua.LuaHookManager", methodName = "TriggerHook")
    @Uses({"luaEngine"})
    public static class TriggerHook {
        @Patch.OnEnter
        public static void enter(@Patch.Local("g") boolean g) { g = gateEnter(null); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Local("g") boolean g) { if (g) gateExit(); }
    }

    // ---- luaFileWriteThrottle: held getFileWriter writes (Tasks 5-6) ----

    /** getFileWriter entry: a held LuaFileWriter, or null to run stock. */
    public static Object onFileWriter(String name, boolean create, boolean append) {
        if (!LuaFiles.active() || name == null) return null;
        try { return LuaFiles.onOpen(name, create, append, System.nanoTime()); }
        catch (Throwable t) { LuaFiles.guard.fail(t); return null; }
    }

    /** getFileWriter exit after a stock open (ret is the stock writer, null when stock refused). */
    public static void onFileWriterOpened(String name, boolean append, Object ret) {
        if (!LuaFiles.guard.on || ret == null || name == null) return;
        try { LuaFiles.onStockOpened(name, append, ret, System.nanoTime()); }
        catch (Throwable t) { LuaFiles.guard.fail(t); }
    }

    /** getFileReader / getFileInput / getFileOutput entry: held text of that name reaches the disk first. */
    public static void onFileRead(String name) {
        if (!LuaFiles.active() || name == null) return;
        try { LuaFiles.beforeRead(name); } catch (Throwable t) { LuaFiles.guard.fail(t); }
    }

    /** GameWindow.frameStep exit: write the held files whose window ended. */
    public static void onFrameEndFiles() {
        if (!LuaFiles.active()) return;
        try { LuaFiles.tick(System.nanoTime()); } catch (Throwable t) { LuaFiles.guard.fail(t); }
    }

    @Patch(className = "zombie.Lua.LuaManager$GlobalObject", methodName = "getFileWriter")
    @Uses({"logs"})
    public static class FileWriter {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String name, @Patch.Argument(1) boolean create, @Patch.Argument(2) boolean append,
                                    @Patch.Local("w") Object w) {
            w = onFileWriter(name, create, append);
            return w != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Argument(0) String name, @Patch.Argument(2) boolean append,
                                @Patch.Return(readOnly = false) zombie.Lua.LuaManager.GlobalObject.LuaFileWriter ret,
                                @Patch.Local("w") Object w) {
            if (w != null) ret = (zombie.Lua.LuaManager.GlobalObject.LuaFileWriter) w;
            else onFileWriterOpened(name, append, ret);
        }
    }

    @Patch(className = "zombie.Lua.LuaManager$GlobalObject", methodName = "getFileReader")
    @Uses({"logs"})
    public static class FileReader {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) String name) { onFileRead(name); }
    }

    @Patch(className = "zombie.Lua.LuaManager$GlobalObject", methodName = "getFileInput")
    @Uses({"logs"})
    public static class FileInput {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) String name) { onFileRead(name); }
    }

    @Patch(className = "zombie.Lua.LuaManager$GlobalObject", methodName = "getFileOutput")
    @Uses({"logs"})
    public static class FileOutput {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) String name) { onFileRead(name); }
    }

    // kahluaPoolDoublePut: a failed overload search returns the last MethodArguments to the pool twice;
    // ---- kahluaPoolDoublePut, bodyLocationOnce, luaListWalk, luaBreakpointSkip, kahluaTableAlloc, luaRequireIndex, luaCallInvoker (logic in KahluaRuntime) ----

    @Patch(className = "se.krka.kahlua.integration.expose.MethodArguments", methodName = "put")
    @Uses({"kahluaPoolDoublePut"})
    public static class PoolPut {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) MethodArguments args) {
            if (!KahluaRuntime.poolGuard.on) return false;
            try { return KahluaRuntime.isPooled(args); }
            catch (Throwable t) { KahluaRuntime.poolGuard.fail(t); return false; }
        }
    }

    @Patch(className = "zombie.Lua.LuaManager$GlobalObject", methodName = "getAllItemsForBodyLocation")
    @Uses({"lookups"})
    public static class BodyLocation {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String location, @Patch.Local("r") se.krka.kahlua.vm.KahluaTable r) {
            if (!KahluaRuntime.bodyLocGuard.on) return false;
            try {
                r = KahluaRuntime.getAllItemsForBodyLocationOnce(location, zombie.scripting.ScriptManager.instance.getAllItems());
                return r != null;
            } catch (Throwable t) { KahluaRuntime.bodyLocGuard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) se.krka.kahlua.vm.KahluaTable ret,
                                @Patch.Local("r") se.krka.kahlua.vm.KahluaTable r) {
            if (r != null) ret = r;
        }
    }

    @Patch(className = "zombie.Lua.LuaManager", methodName = "searchFolders")
    @Uses({"luaEngine", "loadCache"})
    public static class ListWalk {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) java.net.URI uri, @Patch.Argument(1) java.io.File dir) {
            if (!KahluaRuntime.walkGuard.on && !BootDirs.guard.on) return false;
            try {
                if (uri == null || dir == null || zombie.Lua.LuaManager.loadList == null) return false;
                if (KahluaRuntime.walkTainted(dir)) return false;
                java.util.List<String> out = new ArrayList<>();
                if (KahluaRuntime.walkGuard.on) KahluaRuntime.walkFolders(uri, dir, out);
                else if (!KahluaRuntime.tableWalkFolders(uri, dir, out)) return false;
                zombie.Lua.LuaManager.loadList.addAll(out);
                return true;
            } catch (Throwable t) { KahluaRuntime.walkGuard.fail(t); return false; }
        }
    }

    @Patch(className = "se.krka.kahlua.vm.KahluaThread", methodName = "hasDataBreakpoint")
    @Uses({"luaEngine"})
    public static class HasData {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Local("s") boolean s) {
            s = KahluaRuntime.bpDataEmpty(self);
            return s;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.Local("s") boolean s) {
            if (s) ret = false;
        }
    }

    @Patch(className = "se.krka.kahlua.vm.KahluaThread", methodName = "hasReadDataBreakpoint")
    @Uses({"luaEngine"})
    public static class HasReadData {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Local("s") boolean s) {
            s = KahluaRuntime.bpReadDataEmpty(self);
            return s;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret, @Patch.Local("s") boolean s) {
            if (s) ret = false;
        }
    }

    // fastDebugLua: the breakpoint maps changed, so LuaDebugGate.bp follows. (luaBreakpointSkip once skipped toggleBreakOnRead while every map was
    // empty, which made the first read breakpoint impossible to set; the three methods now run as stock and refresh afterwards.)
    @Patch(className = "se.krka.kahlua.vm.KahluaThread", methodName = "breakpointToggle")
    @Uses({"luaEngine"})
    public static class BpToggled {
        @Patch.OnExit
        public static void exit(@Patch.This Object self) { LuaDebugGate.refresh(self); }
    }

    @Patch(className = "se.krka.kahlua.vm.KahluaThread", methodName = "toggleBreakOnChange")
    @Uses({"luaEngine"})
    public static class BpChangeToggled {
        @Patch.OnExit
        public static void exit(@Patch.This Object self) { LuaDebugGate.refresh(self); }
    }

    @Patch(className = "se.krka.kahlua.vm.KahluaThread", methodName = "toggleBreakOnRead")
    @Uses({"luaEngine"})
    public static class ToggleRead {
        @Patch.OnExit
        public static void exit(@Patch.This Object self) { LuaDebugGate.refresh(self); }
    }

    @Patch(className = "se.krka.kahlua.vm.KahluaThread", methodName = "setLocalVarToStack")
    @Uses({"luaEngine"})
    public static class SetLocalVar {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            return KahluaRuntime.bpAllEmpty(self);
        }
    }

    @Patch(className = "zombie.ui.UIManager", methodName = "debugBreakpoint")
    @Uses({"luaEngine"})
    public static class DebugBp {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            return KahluaRuntime.bpAllEmpty(zombie.ui.UIManager.defaultthread);
        }
    }

    @Patch(className = "se.krka.kahlua.j2se.J2SEPlatform", methodName = "newTable")
    @Uses({"luaEngine"})
    public static class TableAlloc {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Local("r") Object r) {
            if (!KahluaRuntime.taGuard.on) return false;
            try { r = KahluaRuntime.newTablePresized(); return true; }
            catch (Throwable t) { KahluaRuntime.taGuard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) se.krka.kahlua.vm.KahluaTable ret, @Patch.Local("r") Object r) {
            if (r != null) ret = (se.krka.kahlua.vm.KahluaTable) r;
        }
    }

    @Patch(className = "zombie.Lua.LuaManager", methodName = "init")
    @Uses({"luaEngine"})
    public static class LoadedIndex {
        @Patch.OnExit
        public static void exit() {
            KahluaRuntime.swapLoadedIndex();
        }
    }

    // ---- luaStringPool: string pattern matching clones pointers without the synchronized pool during load ----

    @Patch(className = "se.krka.kahlua.stdlib.StringLib$Allocations", methodName = "allocStringPointer")
    @Uses({"luaEngine"})
    public static class StringPointerAlloc {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() {
            try { return StringPool.skip(); } catch (Throwable t) { StringPool.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.This Object allocations, @Patch.Return(readOnly = false) se.krka.kahlua.stdlib.StringLib.StringPointer pointer) {
            if (pointer == null) pointer = StringPool.fresh(allocations);
        }
    }

    @Patch(className = "se.krka.kahlua.stdlib.StringLib", methodName = "onLoadingFinished")
    @Uses({"luaEngine"})
    public static class StringPoolInPlay {
        @Patch.OnExit
        public static void exit() {
            StringPool.loadingFinished();
        }
    }

    /** Unified MethodCaller.call adapter: runs UI/census/boundary observation (on main thread) before optional MethodHandle dispatch. */
    @Patch(className = "se.krka.kahlua.integration.expose.caller.MethodCaller", methodName = "call")
    @Uses({"luaEngine", "uiCensus", "ui", "uiRetainCheck", "luaBoundary", "luaBudget"})
    public static class CallInvoker {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This se.krka.kahlua.integration.expose.caller.MethodCaller mc, @Patch.Argument(0) Object self,
                                    @Patch.Argument(1) se.krka.kahlua.integration.expose.ReturnValues rv, @Patch.Argument(2) Object[] args) {
            UiPatches.onJavaCallEnter(mc, self, args);
            if (!KahluaRuntime.invGuard.on) return false;
            try { return KahluaRuntime.callThrough(mc, self, rv, args); }
            catch (Throwable t) { KahluaRuntime.invGuard.fail(t); return false; }
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() {
            UiPatches.onJavaCallExit();
        }
    }

    // luaIndexCache (Plan 34 L-INDEX): the __index walk of a miss in an instance's own map; see LuaIndex.
    @Patch(className = "se.krka.kahlua.vm.KahluaThread", methodName = "tableget", strictMatch = true)
    @Uses({"luaEngine"})
    public static class IndexGet {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object table, @Patch.Argument(1) Object key, @Patch.Local("v") Object v) {
            if (!LuaIndex.on || Core.debug) return false;
            try {
                Object r = LuaIndex.get(table, key);
                if (r == LuaIndex.UNHANDLED) return false;
                v = r == null ? LuaIndex.NIL : r;
                return true;
            } catch (Throwable t) { LuaIndex.guard.fail(t); return false; }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) Object ret, @Patch.Local("v") Object v) {
            if (v != null) ret = v == LuaIndex.NIL ? null : v;
        }
    }

    // luaJavaFast (Plan 33 G3): the call of a covered invoker without the pooled argument and return objects; see LuaFastCall.
    @Patch(className = "se.krka.kahlua.integration.expose.LuaJavaInvoker", methodName = "call", strictMatch = true)
    @Uses({"luaEngine"})
    public static class FastCall {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This se.krka.kahlua.integration.expose.LuaJavaInvoker self, @Patch.Argument(0) se.krka.kahlua.vm.LuaCallFrame f,
                                    @Patch.Argument(1) int n, @Patch.Local("v") Object v) {
            if (!LuaFastCall.guard.on) return false;
            int r = LuaFastCall.fast(self, f, n);
            if (r < 0) return false;
            v = r;
            return true;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret, @Patch.Local("v") Object v) {
            if (v != null) ret = (Integer) v;
        }
    }
}
