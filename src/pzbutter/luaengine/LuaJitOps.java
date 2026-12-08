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

    /** KahluaThread's private helpers and its meta_ops table through a private lookup (no member is added to the class: it is defined before our transformer runs), bound once (static final: C2 folds them). A failure here switches the JIT off through the guard. */
    static final class B {
        static final MethodHandle BIN_META, COMP_META, META, MATH;
        static final String[] META_OPS;
        static {
            try {
                MethodHandles.Lookup pub = MethodHandles.privateLookupIn(KahluaThread.class, MethodHandles.lookup());
                Class<?> vm = KahluaThread.class;
                BIN_META = pub.findVirtual(vm, "getBinMetaOp", MethodType.methodType(Object.class, Object.class, Object.class, String.class));
                COMP_META = pub.findVirtual(vm, "getCompMetaOp", MethodType.methodType(Object.class, Object.class, Object.class, String.class));
                META = pub.findVirtual(vm, "getMetaOp", MethodType.methodType(Object.class, Object.class, String.class));
                MATH = pub.findVirtual(vm, "primitiveMath", MethodType.methodType(Double.class, Double.class, Double.class, int.class));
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

    static void GETTABLE(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Object tbl = f.get(b);
        Object key = rk(f, f.closure.prototype, c);
        f.set(a, t.tableget(tbl, key));
    }

    static void SETTABLE(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Prototype p = f.closure.prototype;
        Object tbl = f.get(a);
        Object key = rk(f, p, b), v = rk(f, p, c);
        t.tableSet(tbl, key, v);
    }

    static void NEWTABLE(KahluaThread t, LuaCallFrame f, int pc, int a) {
        f.pc = pc + 1;
        f.set(a, t.getPlatform().newTable());
    }

    /** R(A+1) := R(B); R(A) := R(B)[RK(C)]. */
    static void SELF(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Object key = rk(f, f.closure.prototype, c);
        Object o = f.get(b);
        KahluaThread.lastCallFrame = f;
        Object fn = t.tableget(o, key);
        f.set(a, fn);
        f.set(a + 1, o);
    }

    static void LEN(KahluaThread t, LuaCallFrame f, int pc, int a, int b) {
        f.pc = pc + 1;
        Object o = f.get(b);
        Object res;
        if (o instanceof KahluaTable tb) res = KahluaUtil.toDouble((long) tb.len());
        else if (o instanceof String str) res = KahluaUtil.toDouble((long) str.length());
        else {
            try {
                Object mm = (Object) B.META.invokeExact(t, o, "__len");
                if (mm == null) t.doStacktraceProper(f);
                KahluaUtil.luaAssert(mm != null, "__len not defined for operand");
                res = t.call(mm, o, null, null);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable e) {
                throw new RuntimeException(e);
            }
        }
        f.set(a, res);
    }

    /** R(A) := R(B) .. ... .. R(C), from the right (stock case 21; the stock shared StringBuilder is private, a local one is the same text). */
    static void CONCAT(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        int i = b, j = c;
        Object acc = f.get(j--);
        try {
            while (i <= j) {
                String s = KahluaUtil.rawTostring(acc);
                if (s != null) {
                    int count = 0;
                    for (int k = j; i <= k; k--) {
                        if (KahluaUtil.rawTostring(f.get(k)) == null) break;
                        count++;
                    }
                    if (count > 0) {
                        StringBuilder sb = new StringBuilder();
                        for (int m = j - count + 1; m <= j; m++) sb.append(KahluaUtil.rawTostring(f.get(m)));
                        sb.append(s);
                        acc = sb.toString();
                        j -= count;
                    }
                }
                if (i <= j) {
                    Object lhs = f.get(j);
                    Object mm = (Object) B.BIN_META.invokeExact(t, lhs, acc, "__concat");
                    if (mm == null) KahluaUtil.fail("__concat not defined for operands: " + String.valueOf(lhs) + " and " + String.valueOf(acc));
                    acc = t.call(mm, lhs, acc, null);
                    j--;
                }
            }
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new RuntimeException(e);
        }
        f.set(a, acc);
    }

    /** Generic for: calls R(A)(R(A+1), R(A+2)) into R(A+3).. ; true (skip the loop's jump) when the first result is nil. */
    static boolean TFORLOOP(KahluaThread t, LuaCallFrame f, int pc, int a, int c) {
        f.pc = pc + 1;
        f.setTop(a + 6);
        f.stackCopy(a, a + 3, 3);
        t.call(2);
        f.clearFromIndex(a + 3 + c);
        f.setPrototypeStacksize();
        Object v = f.get(a + 3);
        if (v != null) {
            f.set(a + 2, v);
            return false;
        }
        return true;
    }

    /** R(A)[(C-1)*50 + i] := R(A+i), 1 <= i <= B (B = 0: up to the top); C = 0: the count is the next code word, which is skipped. */
    static void SETLIST(LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        if (b == 0) b = f.getTop() - a - 1;
        if (c == 0) {
            c = f.closure.prototype.code[pc + 1];
            f.pc = pc + 2;
        }
        int offset = (c - 1) * 50;
        KahluaTable tbl = (KahluaTable) f.get(a);
        for (int i = 1; i <= b; i++) tbl.rawset(KahluaUtil.toDouble((long) (offset + i)), f.get(a + i));
    }

    static void CLOSE(LuaCallFrame f, int pc, int a) {
        f.pc = pc + 1;
        f.closeUpvalues(a);
    }

    /** The upvalue pseudo-words that follow (MOVE: capture a register, GETUPVAL: share the enclosing one) are read here; the compiler continues after them. */
    static void CLOSURE(LuaCallFrame f, int pc, int a, int bx) {
        f.pc = pc + 1;
        LuaClosure parent = f.closure;
        Prototype sub = parent.prototype.prototypes[bx];
        LuaClosure cl = new LuaClosure(sub, parent.env);
        f.set(a, cl);
        int[] code = parent.prototype.code;
        for (int i = 0; i < sub.numUpvalues; i++) {
            int w = code[pc + 1 + i];
            int b = (w >>> 23) & 511;
            switch (w & 63) {
                case 0 -> cl.upvalues[i] = f.findUpvalue(b);
                case 4 -> cl.upvalues[i] = parent.upvalues[b];
                default -> { }
            }
        }
        f.pc = pc + 1 + sub.numUpvalues;
    }

    static void VARARG(LuaCallFrame f, int pc, int a, int b) {
        f.pc = pc + 1;
        f.pushVarargs(a, b - 1);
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
