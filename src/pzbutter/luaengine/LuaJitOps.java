package pzbutter;

import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.KahluaUtil;
import se.krka.kahlua.vm.LuaCallFrame;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.Prototype;
import se.krka.kahlua.vm.UpValue;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * luaJit (C-172): one static method per inline opcode, a port of the stock luaMainloop case body (javap, 42.22) with the
 * operands passed as constants. HOT: runs for every compiled Lua instruction. {@code pc} is the instruction's own index;
 * the first statement stores {@code pc + 1}, the value the interpreter holds while it runs the instruction (errors and
 * the hitch sampler read it). The stock bodies' {@code Core.debug && LuaManager.thread == this} line-tracking is left out:
 * the JIT is never entered in debug mode. A conditional op returns true when the next instruction is skipped.
 */
// TODO: Variant rounds (V-038)
final class LuaJitOps {
    private LuaJitOps() {}

    static void MOVE(LuaCallFrame f, int pc, int a, int b) {
        f.pc = pc + 1;
        f.set(a, f.get(b));
    }

    static void LOADK(LuaCallFrame f, int pc, int a, int bx) {
        f.pc = pc + 1;
        f.set(a, f.closure.prototype.constants[bx]);
    }

    /** Returns true when C != 0: the next instruction is skipped. */
    static boolean LOADBOOL(LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        f.set(a, b != 0 ? Boolean.TRUE : Boolean.FALSE);
        return c != 0;
    }

    static void LOADNIL(LuaCallFrame f, int pc, int a, int b) {
        f.pc = pc + 1;
        f.stackClear(a, b);
    }

    static void GETUPVAL(LuaCallFrame f, int pc, int a, int b) {
        f.pc = pc + 1;
        UpValue u = f.closure.upvalues[b];
        f.set(a, u.getValue());
    }

    static void SETUPVAL(LuaCallFrame f, int pc, int a, int b) {
        f.pc = pc + 1;
        UpValue u = f.closure.upvalues[b];
        u.setValue(f.get(a));
    }

    static void NOT(LuaCallFrame f, int pc, int a, int b) {
        f.pc = pc + 1;
        Object v = f.get(b);
        f.set(a, KahluaUtil.toBoolean(!KahluaUtil.boolEval(v)));
    }

    /** True: skip the next instruction (stock: pc++ when boolEval(R(A)) == (C == 0)). */
    static boolean TEST(LuaCallFrame f, int pc, int a, int c) {
        f.pc = pc + 1;
        return KahluaUtil.boolEval(f.get(a)) == (c == 0);
    }

    /** True: skip the next instruction; otherwise R(A) := R(B). */
    static boolean TESTSET(LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Object v = f.get(b);
        if (KahluaUtil.boolEval(v) == (c == 0)) return true;
        f.set(a, v);
        return false;
    }

    /** The rewritten KahluaThread's public bridges and its private meta_ops table, bound once (static final: C2 folds them). A failure here switches the JIT off through the guard. */
    static final class B {
        static final MethodHandle BIN_META, COMP_META, META, MATH;
        static final String[] META_OPS;
        static {
            try {
                MethodHandles.Lookup pub = MethodHandles.publicLookup();
                Class<?> vm = KahluaThread.class;
                BIN_META = pub.findStatic(vm, "pzb$getBinMetaOp", MethodType.methodType(Object.class, KahluaThread.class, Object.class, Object.class, String.class));
                COMP_META = pub.findStatic(vm, "pzb$getCompMetaOp", MethodType.methodType(Object.class, KahluaThread.class, Object.class, Object.class, String.class));
                META = pub.findStatic(vm, "pzb$getMetaOp", MethodType.methodType(Object.class, KahluaThread.class, Object.class, String.class));
                MATH = pub.findStatic(vm, "pzb$primitiveMath", MethodType.methodType(Double.class, KahluaThread.class, Double.class, Double.class, int.class));
                var f = vm.getDeclaredField("meta_ops");
                f.setAccessible(true);
                META_OPS = (String[]) f.get(null);
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
    }

    /** RK(x): a register, or a constant when x >= 256 (stock getRegisterOrConstant). */
    private static Object rk(LuaCallFrame f, Prototype p, int x) {
        return x >= 256 ? p.constants[x - 256] : f.get(x);
    }

    /** ADD..POW: stock case 12-17, op = the opcode (index into meta_ops). */
    private static void arith(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c, int op) {
        f.pc = pc + 1;
        Prototype p = f.closure.prototype;
        Object rb = rk(f, p, b), rc = rk(f, p, c);
        Double x, y;
        Object res;
        try {
            if ((x = KahluaUtil.rawTonumber(rb)) != null && (y = KahluaUtil.rawTonumber(rc)) != null) {
                res = (Double) B.MATH.invokeExact(t, x, y, op);
            } else {
                String name = B.META_OPS[op];
                Object fn = (Object) B.BIN_META.invokeExact(t, rb, rc, name);
                if (fn == null) {
                    t.doStacktraceProper(f);
                    String where = "unknown";
                    if (f.closure.debugName != null) where = f.closure.debugName;
                    else if (p.name != null) where = p.name;
                    KahluaUtil.fail(name + " not defined for operands in " + where);
                }
                res = t.call(fn, rb, rc, null);
            }
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new RuntimeException(e);
        }
        f.set(a, res);
    }

    static void ADD(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) { arith(t, f, pc, a, b, c, 12); }
    static void SUB(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) { arith(t, f, pc, a, b, c, 13); }
    static void MUL(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) { arith(t, f, pc, a, b, c, 14); }
    static void DIV(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) { arith(t, f, pc, a, b, c, 15); }
    static void MOD(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) { arith(t, f, pc, a, b, c, 16); }
    static void POW(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) { arith(t, f, pc, a, b, c, 17); }

    /** EQ, LT, LE: stock case 23-25, op = the opcode. True: skip the next instruction (the result equals (A == 0)). */
    private static boolean compare(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c, int op) {
        f.pc = pc + 1;
        Prototype p = f.closure.prototype;
        Object rb = rk(f, p, b), rc = rk(f, p, c);
        boolean cond;
        if (rb instanceof Double && rc instanceof Double) {
            double x = KahluaUtil.fromDouble(rb), y = KahluaUtil.fromDouble(rc);
            cond = op == 23 ? x == y : op == 24 ? x < y : x <= y;
        } else if (rb instanceof String sb && rc instanceof String sc) {
            if (op == 23) cond = rb.equals(rc);
            else { int cmp = sb.compareTo(sc); cond = op == 24 ? cmp < 0 : cmp <= 0; }
        } else if (rb == rc && op == 23) {
            cond = true;
        } else {
            boolean swapped = false;
            String name = B.META_OPS[op];
            try {
                Object mm = (Object) B.COMP_META.invokeExact(t, rb, rc, name);
                if (mm == null && op == 25) {
                    mm = (Object) B.COMP_META.invokeExact(t, rb, rc, "__lt");
                    Object tmp = rb; rb = rc; rc = tmp;
                    swapped = true;
                }
                if (mm == null && op == 23) {
                    cond = se.krka.kahlua.stdlib.BaseLib.luaEquals(rb, rc);
                } else {
                    if (mm == null) {
                        t.doStacktraceProper(f);
                        KahluaUtil.fail(name + " not defined for operand");
                    }
                    cond = KahluaUtil.boolEval(t.call(mm, rb, rc, null));
                }
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new RuntimeException(e);
            }
            if (swapped) cond = !cond;
        }
        return cond == (a == 0);
    }

    static boolean EQ(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) { return compare(t, f, pc, a, b, c, 23); }
    static boolean LT(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) { return compare(t, f, pc, a, b, c, 24); }
    static boolean LE(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) { return compare(t, f, pc, a, b, c, 25); }

    static void GETGLOBAL(KahluaThread t, LuaCallFrame f, int pc, int a, int bx) {
        f.pc = pc + 1;
        LuaClosure cl = f.closure;
        f.set(a, t.tableget(cl.env, cl.prototype.constants[bx]));
    }

    static void SETGLOBAL(KahluaThread t, LuaCallFrame f, int pc, int a, int bx) {
        f.pc = pc + 1;
        LuaClosure cl = f.closure;
        Object v = f.get(a), k = cl.prototype.constants[bx];
        if (v instanceof LuaClosure lc && k instanceof String) lc.debugName = k.toString();
        if (se.krka.kahlua.luaj.compiler.LuaCompiler.rewriteEvents) {
            Object old = cl.env.rawget(k);
            if (old instanceof KahluaTable && old != v) ((se.krka.kahlua.j2se.KahluaTableImpl) old).setRewriteTable(v);
        }
        t.tableSet(cl.env, k, v);
    }

    static void UNM(KahluaThread t, LuaCallFrame f, int pc, int a, int b) {
        f.pc = pc + 1;
        Object v = f.get(b);
        Double n = KahluaUtil.rawTonumber(v);
        Object res;
        if (n != null) res = KahluaUtil.toDouble(-KahluaUtil.fromDouble(n));
        else {
            try {
                Object mm = (Object) B.META.invokeExact(t, v, "__unm");
                res = t.call(mm, v, null, null);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new RuntimeException(e);
            }
        }
        f.set(a, res);
    }

    /** R(A) -= R(A+2); the compiler emits the jump of sBx. */
    static void FORPREP(LuaCallFrame f, int pc, int a) {
        f.pc = pc + 1;
        double init = KahluaUtil.fromDouble(f.get(a)), step = KahluaUtil.fromDouble(f.get(a + 2));
        f.set(a, KahluaUtil.toDouble(init - step));
    }

    /** True: jump back by sBx (the compiler emits it). */
    static boolean FORLOOP(LuaCallFrame f, int pc, int a) {
        f.pc = pc + 1;
        double idx = KahluaUtil.fromDouble(f.get(a)), limit = KahluaUtil.fromDouble(f.get(a + 1)), step = KahluaUtil.fromDouble(f.get(a + 2));
        idx += step;
        Double nv = KahluaUtil.toDouble(idx);
        f.set(a, nv);
        if (step > 0 ? idx <= limit : idx >= limit) {
            f.set(a + 3, nv);
            return true;
        }
        f.clearFromIndex(a);
        return false;
    }
}
