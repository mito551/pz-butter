package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.WeakHashMap;

import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.integration.expose.LuaJavaInvoker;
import se.krka.kahlua.integration.expose.MultiLuaJavaInvoker;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaCallFrame;
import se.krka.kahlua.vm.LuaClosure;

/**
 * luaLoadPrefilter (Plan 34 L-PRE, Parity): an event handler that takes one map square is traced while it runs. A run that
 * did nothing is remembered under the square's signature, with every global, upvalue and table entry it read; on a later
 * square with the same signature, and those reads unchanged, the handler is not called. A run counts as "did nothing" only if
 * it returned normally, ran no store, length or generic-for instruction, and called no Java function outside a short list of
 * getters whose answers the signature holds. Anything unknown keeps the handler running. 1 skip in {@value #AUDIT} runs
 * anyway; an effect there drops what the handler learned.
 * ponytail: a mod that replaces a method on a Java class's metatable after a handler was learned is seen only at an audit.
 * ponytail: a handler using pcall, pairs or any other unlisted function always runs.
 * ponytail: the signature is built once per handler and square; if the A/B shows its cost, cache it for one event raise.
 * Game thread only; the trace state is plain static fields.
 */
@On(Threads.Kind.MAIN)
public final class LuaLoadGate {
    private LuaLoadGate() {}

    static final Guard guard = new Guard("luaLoadPrefilter");

    static final int AUDIT = 64;
    private static final int MAX_READS = 256, MAX_SIGNATURES = 4096, GIVE_UP = 512;

    /** What the trace knows about the square: swapped by the tests, which have no game world. */
    interface World {
        /** Everything the listed getters can answer for this argument, or null if it is not a map square. */
        List<Object> signature(Object arg);
        /** Whether method {@code name} on {@code self}, a value reached from the square, answers from the signature alone. */
        boolean getter(Object self, boolean isSquare, String name);
    }

    static World world = new GameWorld();
    /** devLuaLoadCheck: every call runs, and a wrong skip is reported. */
    static boolean check;

    private static final class Learned {
        final HashMap<List<Object>, Object[]> clean = new HashMap<>();   // signature -> reads, as (container, key, value)
        int skips, cleanRuns, dirtyRuns;
    }

    private static final WeakHashMap<Object, Learned> LEARNED = new WeakHashMap<>();

    private static KahluaTable environment;

    /** Read by the interpreter before each instruction. */
    public static boolean tracing;
    private static Thread tracer;
    private static KahluaThread vm;
    private static LuaClosure root;
    private static LuaCallFrame rootFrame;
    private static Object origin;
    private static boolean dirty, returned;
    private static final ArrayList<Object> reads = new ArrayList<>();
    private static final IdentityHashMap<Object, Boolean> reached = new IdentityHashMap<>();

    static long skipped, ran, wrong;
    private static final Window minute = new Window(60_000_000_000L);

    static void reset() { LEARNED.clear(); environment = null; skipped = ran = wrong = 0; tracing = false; }

    /** Stands where Event.trigger calls a handler. The handler runs at most once; our own failures leave it to the stock call. */
    public static void call(LuaCaller caller, KahluaThread thread, Object handler, Object[] args) {
        Learned l = null;
        List<Object> sig = null;
        boolean wouldSkip = false, traced = false;
        try {
            if (guard.on && !tracing && args != null && args.length == 1 && handler instanceof LuaClosure c && Threads.main()) {
                if (thread.getEnvironment() != environment) { LEARNED.clear(); environment = thread.getEnvironment(); }
                l = LEARNED.computeIfAbsent(c, k -> new Learned());
                if (l.dirtyRuns >= GIVE_UP && l.dirtyRuns / 8 > l.cleanRuns) l = null;   // 9: nearly always acts: not worth tracing
                else if ((sig = world.signature(args[0])) != null) {
                    Object[] known = l.clean.get(sig);
                    if (known != null && unchanged(thread, known)) {
                        if (!check && ++l.skips % AUDIT != 0) { skipped++; report(); return; }
                        wouldSkip = true;
                    }
                    start(thread, c, args[0]);
                    traced = true;
                }
            }
        } catch (Throwable t) {
            if (traced) tracing = false;
            traced = false;
            guard.fail(t);
        }
        if (!traced) { caller.protectedCallVoid(thread, handler, args); return; }
        try {
            caller.protectedCallVoid(thread, handler, args);
        } finally {
            tracing = false;
        }
        try {
            ran++;
            if (returned && !dirty) {
                l.cleanRuns++;
                if (l.clean.size() >= MAX_SIGNATURES) l.clean.clear();
                l.clean.put(sig, reads.toArray());
            } else {
                l.dirtyRuns++;
                if (wouldSkip) {
                    wrong++;
                    Log.say("luaLoadPrefilter: a handler that would have been skipped had an effect (" + ((LuaClosure) handler).prototype + "); its learned squares are dropped");
                    l.clean.clear();
                } else l.clean.remove(sig);
            }
            report();
        } catch (Throwable t) {
            guard.fail(t);
        } finally {
            reads.clear();
            reached.clear();
            origin = null; root = null; rootFrame = null; vm = null; tracer = null;
        }
    }

    private static void start(KahluaThread thread, LuaClosure handler, Object square) {
        reads.clear();
        reached.clear();
        vm = thread; root = handler; origin = square; rootFrame = null;
        dirty = returned = false;
        tracer = Thread.currentThread();
        tracing = true;
    }

    private static void report() {
        long now = System.nanoTime();
        if (minute.due(now) >= 0) {
            Log.say("luaLoadPrefilter: " + skipped + " handler calls skipped, " + ran + " traced, " + wrong + " wrong skips caught");
        }
    }

    // ---- instructions ----

    private static final int GETUPVAL = 4, GETGLOBAL = 5, GETTABLE = 6, SETGLOBAL = 7, SETUPVAL = 8, SETTABLE = 9, SELF = 11,
        ADD = 12, UNM = 18, LEN = 20, CONCAT = 21, EQ = 23, LE = 25, CALL = 28, TAILCALL = 29, RETURN = 30, TFORLOOP = 33, SETLIST = 34;

    /** Woven before the opcode switch of KahluaThread.luaMainloop; frame.pc already points past this instruction. */
    public static void op(int op, LuaCallFrame frame) {
        if (Thread.currentThread() != tracer) return;
        try {
            LuaClosure c = frame.closure;
            if (rootFrame == null && c == root) rootFrame = frame;
            if (dirty) { if (op == RETURN && frame == rootFrame && c == root) returned = true; return; }
            int ins = c.prototype.code[frame.pc - 1];
            switch (op) {
                case SETGLOBAL, SETUPVAL, SETTABLE, SETLIST, TFORLOOP -> dirty = true;
                case LEN -> { if (!(frame.get(ins >>> 23 & 511) instanceof String)) dirty = true; }
                case RETURN -> { if (frame == rootFrame && c == root) returned = true; }
                case GETUPVAL -> {
                    var up = c.upvalues[ins >>> 23 & 511];
                    read(up, null, up.getValue());
                }
                case GETGLOBAL -> readEntry(c.env, c.prototype.constants[ins >>> 14]);
                case GETTABLE, SELF -> {
                    if (frame.get(ins >>> 23 & 511) instanceof KahluaTable t) {
                        int k = ins >>> 14 & 511;
                        readEntry(t, k >= 256 ? c.prototype.constants[k - 256] : frame.get(k));
                    }
                }
                case EQ, EQ + 1, LE -> {
                    // two things with an identity: the answer is about which they are, which no signature holds (and may run __eq/__lt)
                    if (identity(operand(c, frame, ins >>> 23 & 511)) && identity(operand(c, frame, ins >>> 14 & 511))) dirty = true;
                }
                // metamethods are found through metatables, which are not among the recorded reads
                case ADD, ADD + 1, ADD + 2, ADD + 3, ADD + 4, ADD + 5 -> {
                    if (identity(operand(c, frame, ins >>> 23 & 511)) || identity(operand(c, frame, ins >>> 14 & 511))) dirty = true;
                }
                case UNM -> { if (identity(frame.get(ins >>> 23 & 511))) dirty = true; }
                case CONCAT -> { for (int r = ins >>> 23 & 511; r <= (ins >>> 14 & 511); r++) if (identity(frame.get(r))) dirty = true; }
                case CALL, TAILCALL -> {
                    Object f = frame.get(ins >>> 6 & 255);
                    if (!(f instanceof LuaClosure || f instanceof JavaFunction)) dirty = true;   // __call
                }
                default -> {}
            }
        } catch (Throwable t) {
            dirty = true;
        }
    }

    private static Object operand(LuaClosure c, LuaCallFrame frame, int rk) { return rk >= 256 ? c.prototype.constants[rk - 256] : frame.get(rk); }

    /** Anything but a plain value: equal only to itself. */
    private static boolean identity(Object o) { return o != null && !(o instanceof String || o instanceof Double || o instanceof Boolean); }

    private static final Object UNKNOWN = new Object();

    /** The value a table read gives, following __index tables; a function as __index would run code, so it is unknown. */
    private static Object lookup(KahluaTable t, Object key) {
        for (int depth = 0; depth < 16; depth++) {
            Object v = t.rawget(key);
            if (v != null) return v;
            KahluaTable meta = t.getMetatable();
            Object index = meta == null ? null : meta.rawget("__index");
            if (index == null) return null;
            if (!(index instanceof KahluaTable next)) return UNKNOWN;
            t = next;
        }
        return UNKNOWN;
    }

    private static void readEntry(KahluaTable t, Object key) {
        Object v = key == null || identity(key) ? UNKNOWN : lookup(t, key);
        if (v == UNKNOWN) dirty = true;
        else read(t, key, v);
    }

    private static void read(Object container, Object key, Object value) {
        // a global or upvalue still holding this square would look unchanged on the next one, and answer for the wrong square
        if (reads.size() >= MAX_READS * 3 || value != null && (value == origin || reached.containsKey(value))) { dirty = true; return; }
        reads.add(container); reads.add(key); reads.add(value);
    }

    private static boolean unchanged(KahluaThread thread, Object[] known) {
        for (int i = 0; i < known.length; i += 3) {
            Object now = known[i] instanceof se.krka.kahlua.vm.UpValue up ? up.getValue() : lookup((KahluaTable) known[i], known[i + 1]);
            Object was = known[i + 2];
            if (now != was && !((was instanceof Double || was instanceof String) && Objects.equals(was, now))) return false;
        }
        return true;
    }

    // ---- Java calls ----

    /** Stands where KahluaThread.callJava calls the function. */
    public static int callJava(JavaFunction f, LuaCallFrame frame, int nArgs) {
        if (!tracing || dirty || Thread.currentThread() != tracer) return f.call(frame, nArgs);
        boolean listed = false;
        try { listed = listed(f, frame, nArgs); } catch (Throwable t) { /* unknown stays unlisted */ }
        if (!listed) dirty = true;   // before the call: what it does inside is not our concern any more
        int n = f.call(frame, nArgs);
        if (listed && !dirty) {
            try {
                for (int i = frame.getTop() - n; i < frame.getTop(); i++) {
                    Object r = frame.get(i);
                    if (r != null && !(r instanceof String || r instanceof Double || r instanceof Boolean)) reached.put(r, true);
                }
            } catch (Throwable t) { dirty = true; }
        }
        return n;
    }

    private static boolean listed(JavaFunction f, LuaCallFrame frame, int nArgs) throws IllegalAccessException {
        Object self = nArgs > 0 ? frame.get(0) : null;
        if (f instanceof LuaJavaInvoker || f instanceof MultiLuaJavaInvoker) {
            // a global function (isClient) is an invoker too: it is matched by identity below
            if (self != null && (self == origin || reached.containsKey(self))) {
                String name = name(f);
                // the receiver's own method of that name (not a global function given the square), in its plain form
                if (nArgs == (name.equals("get") ? 2 : 1) && world.getter(self, self == origin, name) && method(self, name) == f) return true;
            }
        }
        KahluaTable env = root.env;
        if (f == env.rawget("instanceof")) return self == null || self == origin || reached.containsKey(self);
        return f == env.rawget("isClient") || f == env.rawget("isServer");
    }

    /** What {@code self:name} finds in the class metatable's __index tables; a function there is not run again by us. */
    private static Object method(Object self, String name) {
        return vm.getmetatable(self, true) instanceof KahluaTable meta && meta.rawget("__index") instanceof KahluaTable index ? lookup(index, name) : null;
    }

    private static final java.lang.reflect.Field NAME = nameField();

    private static java.lang.reflect.Field nameField() {
        try {
            var f = LuaJavaInvoker.class.getDeclaredField("name");
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException e) { throw new IllegalStateException(e); }
    }

    private static String name(JavaFunction f) throws IllegalAccessException {
        return f instanceof MultiLuaJavaInvoker m ? m.getMethodName() : (String) NAME.get(f);
    }

    // ---- the game's squares ----

    private static final class GameWorld implements World {
        @Override public List<Object> signature(Object arg) {
            if (!(arg instanceof zombie.iso.IsoGridSquare sq)) return null;
            ArrayList<Object> s = new ArrayList<>(16);
            s.add(sq.getZ());
            s.add(sq.isOutside());
            add(s, GridObjects.list(sq));
            add(s, sq.getWorldObjects());
            add(s, sq.getStaticMovingObjects());
            return s;
        }

        private static void add(ArrayList<Object> s, List<?> objects) {
            s.add(objects.size());
            for (Object o : objects) {
                s.add(o == null ? null : o.getClass());
                if (!(o instanceof zombie.iso.IsoObject io)) continue;
                s.add(io.getName());
                var sprite = io.getSprite();
                s.add(sprite != null);
                s.add(sprite == null ? null : sprite.getName());
                if (o instanceof zombie.iso.objects.IsoWorldInventoryObject w) s.add(w.getItem() == null ? null : w.getItem().getFullType());
            }
        }

        @Override public boolean getter(Object self, boolean isSquare, String name) {
            if (isSquare) return switch (name) {
                case "getObjects", "getWorldObjects", "getStaticMovingObjects", "getZ", "isOutside" -> true;
                default -> false;
            };
            if (self instanceof List<?>) return name.equals("size") || name.equals("get") || name.equals("isEmpty");
            if (self instanceof zombie.iso.objects.IsoWorldInventoryObject && name.equals("getItem")) return true;
            if (self instanceof zombie.iso.IsoObject) return name.equals("getSprite") || name.equals("getName");
            if (self instanceof zombie.iso.sprite.IsoSprite) return name.equals("getName");
            return self instanceof zombie.inventory.InventoryItem && name.equals("getFullType");
        }
    }

    // ---- rewrites ----

    private static final ClassDesc GATE = ClassDesc.of("pzbutter.LuaLoadGate"), FRAME = ClassDesc.of("se.krka.kahlua.vm.LuaCallFrame");
    static final String THREAD = "se/krka/kahlua/vm/KahluaThread";

    /** KahluaThread: the instruction hook before the opcode switch, and callJava's call through us. Both or neither. */
    static byte[] rewriteThread(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(THREAD)) return pzbutter.Miss.because("LuaLoadGate.rewriteThread: !m.thisClass().asInternalName().equals(THREAD)");
        int[] sites = new int[2];
        ClassTransform ops = ClassTransform.transformingMethodBodies(mm -> mm.methodName().equalsString("luaMainloop"), new CodeTransform() {
            int slot = -1, frameSlot = -1;   // frameSlot: the local the instruction fetch reads pc from
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof LoadInstruction l && l.typeKind() == java.lang.classfile.TypeKind.REFERENCE) slot = l.slot();
                else if (sites[0] == 0 && e instanceof FieldInstruction f && f.opcode() == Opcode.GETFIELD && f.name().equalsString("pc")) frameSlot = slot;
                if (e instanceof TableSwitchInstruction t && t.highValue() - t.lowValue() > 30 && frameSlot >= 0) {
                    sites[0]++;
                    var off = cb.newLabel();
                    cb.getstatic(GATE, "tracing", ConstantDescs.CD_boolean).ifeq(off)
                        .dup().aload(frameSlot).invokestatic(GATE, "op", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, FRAME))
                        .labelBinding(off);
                }
                cb.with(e);
            }
        });
        ClassTransform java = ClassTransform.transformingMethodBodies(mm -> mm.methodName().equalsString("callJava"), (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("se/krka/kahlua/vm/JavaFunction") && i.name().equalsString("call")) {
                sites[1]++;
                cb.invokestatic(GATE, "callJava", MethodTypeDesc.of(ConstantDescs.CD_int, ClassDesc.of("se.krka.kahlua.vm.JavaFunction"), FRAME, ConstantDescs.CD_int));
            } else cb.with(e);
        });
        ClassFile cf = FastTransform.classFile(loader);
        byte[] out = cf.transformClass(cf.parse(cf.transformClass(m, ops)), java);
        return sites[0] == 1 && sites[1] == 1 ? out : null;
    }

    /** Event.trigger: each handler call goes through the gate. The loop around it stays the game's. */
    static byte[] rewriteEvent(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(LuaRewrites.EVENT)) return pzbutter.Miss.because("LuaLoadGate.rewriteEvent: !m.thisClass().asInternalName().equals(LuaRewrites.EVENT)");
        int[] sites = new int[1];
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString("trigger"), (cb, e) -> {
                if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("se/krka/kahlua/integration/LuaCaller") && i.name().equalsString("protectedCallVoid")
                    && i.type().equalsString("(Lse/krka/kahlua/vm/KahluaThread;Ljava/lang/Object;[Ljava/lang/Object;)V")) {
                    sites[0]++;
                    cb.invokestatic(GATE, "call", MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("se.krka.kahlua.integration.LuaCaller"),
                        ClassDesc.of("se.krka.kahlua.vm.KahluaThread"), ConstantDescs.CD_Object, ConstantDescs.CD_Object.arrayType()));
                } else cb.with(e);
            }));
        if (sites[0] == 0) return pzbutter.Miss.because("LuaLoadGate.rewriteEvent: sites[0] == 0");
        guard.arm();   // the rewrite runs only when the key is on
        check = Settings.flag("devLuaLoadCheck");
        return out;
    }
}
