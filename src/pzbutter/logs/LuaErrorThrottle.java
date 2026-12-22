package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.HashMap;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaCallFrame;

/**
 * luaErrorThrottle (Plan 33 G5): an error raised by the same Lua instruction (function prototype and pc, so changing text in the
 * message does not matter) is formatted the first 3 times; later repeats skip the caller walk, the printing and both stack traces,
 * with one count line every 100. The game's exception counter, popup, error count and error list still advance for each one, with
 * the traces kept from the last formatted time. Only the interpreter's own error handler, on the game thread, and never in debug
 * mode, where the handler also drives the Lua debugger.
 */
@On(Threads.Kind.ANY)
public final class LuaErrorThrottle {
    private LuaErrorThrottle() {}

    static final Guard guard = new Guard("luaErrorThrottle");
    static final String THREAD = "se/krka/kahlua/vm/KahluaThread", LOGGER = "zombie/core/logger/ExceptionLogger";
    static final int SHOWN = 3, EVERY = 100;
    /** ponytail: a mod set with more failing instructions than this starts over, and shows each 3 times again. */
    private static final int FUNCTIONS = 512;

    static final class State {
        int n;
        String java, lua;   // the two entries the game's error list got the last time it formatted this error
    }

    private static final WeakHashMap<Object, HashMap<Integer, State>> seen = new WeakHashMap<>();
    private static State current;
    /** The thread whose error handler is between begin and the stack trace of a repeat; null otherwise. */
    private static volatile Thread skipping;

    static void reset() { seen.clear(); current = null; skipping = null; }

    static State count(Object prototype, int pc) {
        if (seen.size() >= FUNCTIONS && !seen.containsKey(prototype)) seen.clear();
        State s = seen.computeIfAbsent(prototype, k -> new HashMap<>()).computeIfAbsent(pc, k -> new State());
        s.n++;
        return s;
    }

    static boolean due(State s) { return s.n > SHOWN && (s.n - SHOWN) % EVERY == 0; }

    static void arm(State s) { current = s; skipping = Thread.currentThread(); }

    // ---- hooks ----

    /** Start of luaMainloop's error handler. */
    public static void begin(KahluaThread thread) {
        skipping = null;
        current = null;
        if (!guard.on || !Threads.main() || zombie.core.Core.debug) return;
        try {
            LuaCallFrame f = thread.getCurrentCoroutine().currentCallFrame();
            if (f == null || f.closure == null) return;
            State s = count(f.closure.prototype, f.pc);
            current = s;
            if (s.n <= SHOWN || s.java == null || s.lua == null) return;
            if (due(s)) Log.say("luaErrorThrottle: " + s.n + " times so far: " + firstLine(s.java));
            skipping = Thread.currentThread();
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    /** After the handler's stack trace: keeps what the game just put in its error list. */
    public static void end() {
        State s = current;
        if (s == null || !guard.on || !Threads.main()) return;
        current = null;
        try {
            var list = KahluaThread.m_errors_list;
            int n = list.size();
            if (s.n <= SHOWN && n >= 2) { s.java = list.get(n - 2); s.lua = list.get(n - 1); }
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    public static boolean suppressed() { return skipping != null && skipping == Thread.currentThread(); }

    /** In place of the logger's printException call. */
    public static void print(zombie.debug.DebugLogStream out, Throwable t, String message, String prefix, zombie.debug.LogSeverity severity) {
        if (!suppressed()) out.printException(t, message, prefix, severity);
    }

    /** Head of debugException: true adds the kept entry and count, as the method would have. */
    public static boolean skipJava() {
        if (!suppressed()) return false;
        KahluaThread.m_errors_list.add(current.java);
        KahluaThread.errorCount++;
        return true;
    }

    /** Head of doStacktraceProper(frame), the handler's last step: as skipJava, with the list's 40-entry cap. */
    public static boolean skipTrace() {
        if (!suppressed()) return false;
        var list = KahluaThread.m_errors_list;
        while (list.size() >= 40) list.remove(0);
        list.add(current.lua);
        KahluaThread.errorCount++;
        skipping = null;
        current = null;
        return true;
    }

    private static String firstLine(String s) {
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i);
    }

    // ---- rewrites ----

    private static final ClassDesc SELF = ClassDesc.of("pzbutter.LuaErrorThrottle");
    private static final MethodTypeDesc VOID = MethodTypeDesc.of(ConstantDescs.CD_void), BOOL = MethodTypeDesc.of(ConstantDescs.CD_boolean);

    static byte[] rewriteThread(byte[] classFile, ClassLoader loader) {
        int[] sites = new int[4];   // begin, end, debugException head, doStacktraceProper head
        byte[] out = change(classFile, loader, THREAD, m -> named(m, "luaMainloop", "()V") || named(m, "debugException", "(Ljava/lang/Throwable;)V")
                || named(m, "doStacktraceProper", "(Lse/krka/kahlua/vm/LuaCallFrame;)V"), m -> {
            String name = m.methodName().stringValue();
            if (name.equals("luaMainloop")) return new CodeTransform() {
                boolean inHandler;
                @Override public void accept(CodeBuilder cb, CodeElement e) {
                    if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(LOGGER) && i.name().equalsString("logException")
                            && i.type().equalsString("(Ljava/lang/Throwable;)V")) {
                        sites[0]++;
                        inHandler = true;
                        cb.aload(0).invokestatic(SELF, "begin", MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.ofInternalName(THREAD)));
                    }
                    cb.with(e);
                    if (inHandler && e instanceof InvokeInstruction i && i.name().equalsString("doStacktraceProper")) {
                        sites[1]++;
                        inHandler = false;
                        cb.invokestatic(SELF, "end", VOID);
                    }
                }
            };
            boolean java = name.equals("debugException");
            return new CodeTransform() {
                @Override public void atStart(CodeBuilder cb) {
                    sites[java ? 2 : 3]++;
                    var go = cb.newLabel();
                    cb.invokestatic(SELF, java ? "skipJava" : "skipTrace", BOOL).ifeq(go).return_().labelBinding(go);
                }
                @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
            };
        });
        return out != null && sites[0] == 1 && sites[1] == 1 && sites[2] == 1 && sites[3] == 1 ? out : null;
    }

    static byte[] rewriteLogger(byte[] classFile, ClassLoader loader) {
        int[] sites = new int[2];   // caller prefix, print
        byte[] out = change(classFile, loader, LOGGER, m -> named(m, "logException", "(Ljava/lang/Throwable;)V")
                || named(m, "logException", "(Ljava/lang/Throwable;Ljava/lang/String;Ljava/lang/String;Lzombie/debug/DebugType;Lzombie/debug/LogSeverity;)V"), m -> new CodeTransform() {
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof InvokeInstruction i && i.name().equalsString("generateCallerPrefix") && m.methodType().equalsString("(Ljava/lang/Throwable;)V")) {
                    // branches here, so the walk, when it runs, still sees the game's own frames
                    sites[0]++;
                    var walk = cb.newLabel();
                    var done = cb.newLabel();
                    cb.invokestatic(SELF, "suppressed", BOOL).ifeq(walk).ldc("").goto_(done).labelBinding(walk);
                    cb.with(e);
                    cb.labelBinding(done);
                } else if (e instanceof InvokeInstruction i && i.name().equalsString("printException")
                        && i.type().equalsString("(Ljava/lang/Throwable;Ljava/lang/String;Ljava/lang/String;Lzombie/debug/LogSeverity;)V")) {
                    sites[1]++;
                    cb.invokestatic(SELF, "print", MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("zombie.debug.DebugLogStream"),
                        ConstantDescs.CD_Throwable, ConstantDescs.CD_String, ConstantDescs.CD_String, ClassDesc.of("zombie.debug.LogSeverity")));
                } else cb.with(e);
            }
        });
        return out != null && sites[0] == 1 && sites[1] == 1 ? out : null;
    }

    private static boolean named(MethodModel m, String name, String type) {
        return m.methodName().equalsString(name) && m.methodType().equalsString(type);
    }

    private static byte[] change(byte[] classFile, ClassLoader loader, String owner, Predicate<MethodModel> which,
                                 java.util.function.Function<MethodModel, CodeTransform> how) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(owner)) return pzbutter.Miss.because("LuaErrorThrottle.change: !m.thisClass().asInternalName().equals(owner)");
        guard.arm();   // the rewrite runs only when the key is on
        return FastTransform.classFile(loader).transformClass(m, (cb, ce) -> {
            if (ce instanceof MethodModel me && which.test(me)) cb.transformMethod(me, (mb, e) -> {
                if (e instanceof java.lang.classfile.CodeModel code) mb.transformCode(code, how.apply(me));
                else mb.with(e);
            });
            else cb.with(ce);
        });
    }
}
