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
        Object[] st = f.coroutine.objectStack;
        int base = f.localBase;
        st[base + a] = st[base + b];
    }

    static void LOADK(LuaCallFrame f, int pc, int a, int bx) {
        f.pc = pc + 1;
        f.coroutine.objectStack[f.localBase + a] = f.closure.prototype.constants[bx];
    }

    /** Returns true when C != 0: the next instruction is skipped. */
    static boolean LOADBOOL(LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        f.coroutine.objectStack[f.localBase + a] = b != 0 ? Boolean.TRUE : Boolean.FALSE;
        return c != 0;
    }

    static void LOADNIL(LuaCallFrame f, int pc, int a, int b) {
        f.pc = pc + 1;
        f.stackClear(a, b);
    }

    static void GETUPVAL(LuaCallFrame f, int pc, int a, int b) {
        f.pc = pc + 1;
        f.coroutine.objectStack[f.localBase + a] = f.closure.upvalues[b].getValue();
    }

    static void SETUPVAL(LuaCallFrame f, int pc, int a, int b) {
        f.pc = pc + 1;
        f.closure.upvalues[b].setValue(f.coroutine.objectStack[f.localBase + a]);
    }

    static void NOT(LuaCallFrame f, int pc, int a, int b) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack;
        int base = f.localBase;
        Object v = st[base + b];
        st[base + a] = (v == null || v == Boolean.FALSE) ? Boolean.TRUE : Boolean.FALSE;
    }

    /** True: skip the next instruction (stock: pc++ when boolEval(R(A)) == (C == 0)). */
    static boolean TEST(LuaCallFrame f, int pc, int a, int c) {
        f.pc = pc + 1;
        Object v = f.coroutine.objectStack[f.localBase + a];
        return (v != null && v != Boolean.FALSE) == (c == 0);
    }

    /** True: skip the next instruction; otherwise R(A) := R(B). */
    static boolean TESTSET(LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack;
        int base = f.localBase;
        Object v = st[base + b];
        if ((v != null && v != Boolean.FALSE) == (c == 0)) return true;
        st[base + a] = v;
        return false;
    }

    /** KahluaThread's private helpers and its meta_ops table through a private lookup (no member is added to the class: it is defined before our transformer runs), bound once (static final: C2 folds them). A failure here switches the JIT off through the guard. */
    static final class B {
        static final MethodHandle BIN_META, COMP_META, META, MATH, MAINLOOP;
        static final java.lang.invoke.VarHandle COR_TOP, COR_CF_TOP, COR_CF_STACK, COR_LIVE_UV, CF_RET_BASE, CF_FROM_LUA;
        static final String[] META_OPS;
        static {
            try {
                MethodHandles.Lookup pub = MethodHandles.privateLookupIn(KahluaThread.class, MethodHandles.lookup());
                Class<?> vm = KahluaThread.class;
                BIN_META = pub.findVirtual(vm, "getBinMetaOp", MethodType.methodType(Object.class, Object.class, Object.class, String.class));
                COMP_META = pub.findVirtual(vm, "getCompMetaOp", MethodType.methodType(Object.class, Object.class, Object.class, String.class));
                META = pub.findVirtual(vm, "getMetaOp", MethodType.methodType(Object.class, Object.class, String.class));
                MATH = pub.findVirtual(vm, "primitiveMath", MethodType.methodType(Double.class, Double.class, Double.class, int.class));
                MAINLOOP = pub.findVirtual(vm, "luaMainloop", MethodType.methodType(void.class));
                var f = vm.getDeclaredField("meta_ops");
                f.setAccessible(true);
                META_OPS = (String[]) f.get(null);
                MethodHandles.Lookup cl = MethodHandles.privateLookupIn(se.krka.kahlua.vm.Coroutine.class, MethodHandles.lookup());
                COR_TOP = cl.findVarHandle(se.krka.kahlua.vm.Coroutine.class, "top", int.class);
                COR_CF_TOP = cl.findVarHandle(se.krka.kahlua.vm.Coroutine.class, "callFrameTop", int.class);
                COR_CF_STACK = cl.findVarHandle(se.krka.kahlua.vm.Coroutine.class, "callFrameStack", LuaCallFrame[].class);
                COR_LIVE_UV = cl.findVarHandle(se.krka.kahlua.vm.Coroutine.class, "liveUpvalues", java.util.ArrayList.class);
                MethodHandles.Lookup fl = MethodHandles.privateLookupIn(LuaCallFrame.class, MethodHandles.lookup());
                CF_RET_BASE = fl.findVarHandle(LuaCallFrame.class, "returnBase", int.class);
                CF_FROM_LUA = fl.findVarHandle(LuaCallFrame.class, "fromLua", boolean.class);
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
    }

    /** RK(x): a register, or a constant when x >= 256 (stock getRegisterOrConstant). */
    private static Object rk(Object[] st, int base, Prototype p, int x) {
        return x >= 256 ? p.constants[x - 256] : st[base + x];
    }

    /** Fast table lookup bypassing KahluaThread.tableget + KahluaTableImpl double-lookup when safe. */
    private static Object fastGet(KahluaThread t, Object tbl, Object key) {
        if (tbl instanceof se.krka.kahlua.j2se.KahluaTableImpl kt && key != null && kt.getRewriteTable() == null
                && !UiRetain.noting && !UiCensus.active()) {
            Object v = kt.delegate.get(key);
            if (v != null) return v;
            KahluaTable mt = kt.getMetatable();
            if (mt == null) return null;
            return fastGetMeta(t, tbl, mt, key);
        }
        return t.tableget(tbl, key);
    }

    /** Multi-hop table __index fast path (handles PZ UI inheritance chains like Panel:render without t.tableget). */
    private static Object fastGetMeta(KahluaThread t, Object origTbl, KahluaTable mt, Object key) {
        KahluaTable curMt = mt;
        for (int hop = 0; hop < 4; hop++) {
            if (!(curMt instanceof se.krka.kahlua.j2se.KahluaTableImpl mtImpl) || mtImpl.getRewriteTable() != null)
                return t.tableget(origTbl, key);
            Object idx = mtImpl.delegate.get("__index");
            if (idx == null) return null;
            if (!(idx instanceof se.krka.kahlua.j2se.KahluaTableImpl idxTbl) || idxTbl.getRewriteTable() != null)
                return t.tableget(origTbl, key);
            Object v = idxTbl.delegate.get(key);
            if (v != null) return v;
            curMt = idxTbl.getMetatable();
            if (curMt == null) return null;
        }
        return t.tableget(origTbl, key);
    }

    /** Fast table store bypassing KahluaThread.tableSet loop when table has no metatable. */
    private static void fastSet(KahluaThread t, Object tbl, Object key, Object v) {
        if (tbl instanceof se.krka.kahlua.j2se.KahluaTableImpl kt && key != null && kt.getRewriteTable() == null
                && kt.getMetatable() == null && !UiRetain.noting) {
            kt.rawset(key, v);
            return;
        }
        t.tableSet(tbl, key, v);
    }

    /** Slow path for ADD..POW (string coercion or metamethod). */
    private static void arithSlow(KahluaThread t, LuaCallFrame f, int a, Object rb, Object rc, int op) {
        Prototype p = f.closure.prototype;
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
        f.coroutine.objectStack[f.localBase + a] = res;
    }

    static void ADD(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack; int base = f.localBase;
        Object rb = rk(st, base, f.closure.prototype, b), rc = rk(st, base, f.closure.prototype, c);
        if (rb instanceof Double dx && rc instanceof Double dy) { st[base + a] = KahluaUtil.toDouble(dx + dy); return; }
        arithSlow(t, f, a, rb, rc, 12);
    }

    static void SUB(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack; int base = f.localBase;
        Object rb = rk(st, base, f.closure.prototype, b), rc = rk(st, base, f.closure.prototype, c);
        if (rb instanceof Double dx && rc instanceof Double dy) { st[base + a] = KahluaUtil.toDouble(dx - dy); return; }
        arithSlow(t, f, a, rb, rc, 13);
    }

    static void MUL(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack; int base = f.localBase;
        Object rb = rk(st, base, f.closure.prototype, b), rc = rk(st, base, f.closure.prototype, c);
        if (rb instanceof Double dx && rc instanceof Double dy) { st[base + a] = KahluaUtil.toDouble(dx * dy); return; }
        arithSlow(t, f, a, rb, rc, 14);
    }

    static void DIV(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack; int base = f.localBase;
        Object rb = rk(st, base, f.closure.prototype, b), rc = rk(st, base, f.closure.prototype, c);
        if (rb instanceof Double dx && rc instanceof Double dy) { st[base + a] = KahluaUtil.toDouble(dx / dy); return; }
        arithSlow(t, f, a, rb, rc, 15);
    }

    static void MOD(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack; int base = f.localBase;
        Object rb = rk(st, base, f.closure.prototype, b), rc = rk(st, base, f.closure.prototype, c);
        if (rb instanceof Double dx && rc instanceof Double dy) {
            double v1 = dx, v2 = dy;
            double res = v2 == 0.0 ? Double.NaN : v1 - (double) ((int) (v1 / v2)) * v2;
            st[base + a] = KahluaUtil.toDouble(res);
            return;
        }
        arithSlow(t, f, a, rb, rc, 16);
    }

    static void POW(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack; int base = f.localBase;
        Object rb = rk(st, base, f.closure.prototype, b), rc = rk(st, base, f.closure.prototype, c);
        if (rb instanceof Double dx && rc instanceof Double dy) { st[base + a] = KahluaUtil.toDouble(Math.pow(dx, dy)); return; }
        arithSlow(t, f, a, rb, rc, 17);
    }

    /** EQ, LT, LE: stock case 23-25, op = the opcode. True: skip the next instruction (the result equals (A == 0)). */
    private static boolean compare(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c, int op) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack; int base = f.localBase;
        Prototype p = f.closure.prototype;
        Object rb = rk(st, base, p, b), rc = rk(st, base, p, c);
        boolean cond;
        if (rb instanceof Double dx && rc instanceof Double dy) {
            double x = dx, y = dy;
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
        f.coroutine.objectStack[f.localBase + a] = fastGet(t, cl.env, cl.prototype.constants[bx]);
    }

    static void SETGLOBAL(KahluaThread t, LuaCallFrame f, int pc, int a, int bx) {
        f.pc = pc + 1;
        LuaClosure cl = f.closure;
        Object v = f.coroutine.objectStack[f.localBase + a], k = cl.prototype.constants[bx];
        if (v instanceof LuaClosure lc && k instanceof String) lc.debugName = k.toString();
        if (se.krka.kahlua.luaj.compiler.LuaCompiler.rewriteEvents) {
            Object old = cl.env.rawget(k);
            if (old instanceof KahluaTable && old != v) ((se.krka.kahlua.j2se.KahluaTableImpl) old).setRewriteTable(v);
        }
        t.tableSet(cl.env, k, v);
    }

    static void UNM(KahluaThread t, LuaCallFrame f, int pc, int a, int b) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack; int base = f.localBase;
        Object v = st[base + b];
        if (v instanceof Double d) { st[base + a] = KahluaUtil.toDouble(-d); return; }
        Double n = KahluaUtil.rawTonumber(v);
        Object res;
        if (n != null) res = KahluaUtil.toDouble(-n);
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
        st[base + a] = res;
    }

    static void GETTABLE(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack; int base = f.localBase;
        Object tbl = st[base + b];
        Object key = rk(st, base, f.closure.prototype, c);
        st[base + a] = fastGet(t, tbl, key);
    }

    static void SETTABLE(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack; int base = f.localBase;
        Prototype p = f.closure.prototype;
        Object tbl = st[base + a];
        Object key = rk(st, base, p, b), v = rk(st, base, p, c);
        fastSet(t, tbl, key, v);
    }

    static void NEWTABLE(KahluaThread t, LuaCallFrame f, int pc, int a) {
        f.pc = pc + 1;
        f.coroutine.objectStack[f.localBase + a] = t.getPlatform().newTable();
    }

    /** R(A+1) := R(B); R(A) := R(B)[RK(C)]. */
    static void SELF(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack; int base = f.localBase;
        Object key = rk(st, base, f.closure.prototype, c);
        Object o = st[base + b];
        KahluaThread.lastCallFrame = f;
        Object fn = fastGet(t, o, key);
        st[base + a] = fn;
        st[base + a + 1] = o;
    }

    /**
     * Inline CALL (op 28): runs compiled Lua-to-Lua calls directly without returning to luaMainloop.
     * Returns true when the caller must exit to the interpreter (f.pc = pc) for uncommon shapes (varargs, uncompiled callee,
     * __call metamethods, deep recursion, coroutines).
     */
    static boolean CALL(KahluaThread t, LuaCallFrame f, int pc, int a, int b, int c, Object[] ic, int slot) {
        if (b == 0 || f.canYield || t.reset) return true;
        se.krka.kahlua.vm.Coroutine cor = f.coroutine;
        int cfTop = (int) B.COR_CF_TOP.get(cor);
        LuaCallFrame[] cfs = (LuaCallFrame[]) B.COR_CF_STACK.get(cor);
        if (cfTop > 64 || cfTop + 1 >= cfs.length) return true;
        Object[] st = cor.objectStack;
        int base = f.localBase;
        int returnBase = base + a;
        int calleeBase = returnBase + 1;
        int nArgs = b - 1;
        Object fun = st[returnBase];
        if (fun instanceof se.krka.kahlua.integration.expose.LuaJavaInvoker java) return callJava(t, f, cor, cfs, cfTop, st, base, returnBase, pc, nArgs, c, java);
        if (!(fun instanceof LuaClosure callee)) return true;
        Prototype cp = callee.prototype;
        int calleeEnd = calleeBase + cp.maxStacksize;
        if (cp.isVararg || calleeEnd >= st.length) return true;
        LuaJitCompiled sub;
        if (ic[slot] == cp) sub = (LuaJitCompiled) ic[slot + 1];
        else {
            sub = LuaJit.compiledFast(cp);
            if (sub == null) return true;
            ic[slot] = cp;
            ic[slot + 1] = sub;
        }
        f.pc = pc + 1;
        int oldTop = (int) B.COR_TOP.get(cor);
        int clearStart = calleeBase + Math.min(cp.numParams, nArgs);
        int clearEnd = Math.max(oldTop, calleeBase + nArgs + 1);
        for (int k = clearStart; k < clearEnd; k++) st[k] = null;
        LuaCallFrame cf = cfs[cfTop];
        if (cf == null) cfs[cfTop] = cf = new LuaCallFrame(cor);
        cf.closure = callee;
        cf.javaFunction = null;
        cf.localBase = calleeBase;
        B.CF_RET_BASE.set(cf, returnBase);
        cf.nArguments = nArgs;
        B.CF_FROM_LUA.set(cf, false);
        // The record is reused and the game sets this mark only at a call of its own. Left over from an earlier function it made the hook
        // reset the top right before a call that counts its arguments by it: tonumber(f(x)) then got more than one (menu errors, 2026-12-26).
        LuaJit.F.RESTORE_TOP.set(cf, false);
        cf.canYield = false;
        cf.pc = 0;
        B.COR_CF_TOP.set(cor, cfTop + 1);
        B.COR_TOP.set(cor, calleeEnd);
        sub.run(t, cf);
        int[] code = cf.closure.prototype.code;
        int cpc = cf.pc;
        if (!t.reset && cpc >= 0 && cpc < code.length) {
            int w = code[cpc];
            if ((w & 63) == 30) {
                int ra = (w >>> 6) & 255;
                int rb = ((w >>> 23) & 511) - 1;
                if (!((java.util.ArrayList<?>) B.COR_LIVE_UV.get(cor)).isEmpty()) cor.closeUpvalues(calleeBase);
                int curTop = (int) B.COR_TOP.get(cor);
                if (rb == -1) rb = curTop - calleeBase - ra;
                Object[] cur = cor.objectStack;
                if (rb == 1) cur[returnBase] = cur[calleeBase + ra];
                else if (rb == 2) { cur[returnBase] = cur[calleeBase + ra]; cur[returnBase + 1] = cur[calleeBase + ra + 1]; }
                else if (rb > 0) System.arraycopy(cur, calleeBase + ra, cur, returnBase, rb);
                int rEnd = returnBase + rb;
                for (int k = rEnd; k < curTop; k++) cur[k] = null;
                B.COR_CF_TOP.set(cor, cfTop);
                int nextTop = c != 0 ? base + f.closure.prototype.maxStacksize : rEnd;
                if (nextTop > cur.length) cor.setTop(nextTop);
                else B.COR_TOP.set(cor, nextTop);
                return false;
            }
        }
        return callFinishSlow(t, f, cor, base, c);
    }

    /** A method of the game's Java objects, as KahluaThread.callJava does it. Other Java functions (pcall, coroutine, ...) run Lua of their own and stay with the interpreter. */
    private static boolean callJava(KahluaThread t, LuaCallFrame f, se.krka.kahlua.vm.Coroutine cor, LuaCallFrame[] cfs, int cfTop, Object[] st, int base, int returnBase, int pc,
            int nArgs, int c, se.krka.kahlua.integration.expose.LuaJavaInvoker java) {
        f.pc = pc + 1;
        int argEnd = returnBase + 1 + nArgs;
        for (int k = argEnd, top = (int) B.COR_TOP.get(cor); k < top; k++) st[k] = null;
        B.COR_TOP.set(cor, argEnd);
        LuaCallFrame cf = cfs[cfTop];
        if (cf == null) cfs[cfTop] = cf = new LuaCallFrame(cor);
        cf.closure = null;
        cf.javaFunction = java;
        cf.localBase = returnBase + 1;
        B.CF_RET_BASE.set(cf, returnBase);
        cf.nArguments = nArgs;
        B.CF_FROM_LUA.set(cf, false);
        cf.canYield = false;
        cf.pc = 0;
        B.COR_CF_TOP.set(cor, cfTop + 1);
        int n = java.call(cf, nArgs);
        Object[] cur = cor.objectStack;   // the method may have run Lua that grew it
        int curTop = (int) B.COR_TOP.get(cor), end = returnBase + n;
        if (n == 1) cur[returnBase] = cur[curTop - 1];
        else if (n > 0) System.arraycopy(cur, curTop - n, cur, returnBase, n);
        for (int k = end; k < curTop; k++) cur[k] = null;
        B.COR_CF_TOP.set(cor, cfTop);
        int nextTop = c != 0 ? base + f.closure.prototype.maxStacksize : end;
        if (nextTop > cur.length) cor.setTop(nextTop);
        else B.COR_TOP.set(cor, nextTop);
        return false;
    }

    private static boolean callFinishSlow(KahluaThread t, LuaCallFrame f, se.krka.kahlua.vm.Coroutine cor, int base, int c) {
        try { B.MAINLOOP.invokeExact(t); }
        catch (RuntimeException | Error e) { throw e; }
        catch (Throwable e) { throw new RuntimeException(e); }
        if (c != 0 && !t.reset) cor.setTop(base + f.closure.prototype.maxStacksize);
        return false;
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

    /**
     * Inline self-TAILCALL (op 29): when tail-calling the exact same closure (e.g. recursive helpers),
     * reuses the frame in place and returns true so compiled code jumps straight back to pc 0 with zero stack growth.
     * Non-self or uncommon shapes return false and bail to the interpreter at pc.
     */
    static boolean TAILCALL(KahluaThread t, LuaCallFrame f, int pc, int a, int b) {
        if (b == 0 || f.canYield || t.reset) return false;
        se.krka.kahlua.vm.Coroutine cor = f.coroutine;
        Object[] st = cor.objectStack;
        int base = f.localBase;
        Object fun = st[base + a];
        LuaClosure cur = f.closure;
        if (fun != cur) return false;
        Prototype cp = cur.prototype;
        if (cp.isVararg) return false;
        int calleeEnd = base + cp.maxStacksize;
        if (calleeEnd >= st.length) return false;
        if (!((java.util.ArrayList<?>) B.COR_LIVE_UV.get(cor)).isEmpty()) cor.closeUpvalues(base);
        int nArgs = b - 1;
        int oldTop = (int) B.COR_TOP.get(cor);
        if (nArgs > 0) System.arraycopy(st, base + a + 1, st, base, nArgs);
        int clearStart = base + Math.min(cp.numParams, nArgs);
        int clearEnd = Math.max(oldTop, base + a + nArgs + 1);
        for (int k = clearStart; k < clearEnd; k++) st[k] = null;
        f.nArguments = nArgs;
        f.pc = 0;
        B.COR_TOP.set(cor, calleeEnd);
        return true;
    }

    /** Generic for: calls R(A)(R(A+1), R(A+2)) into R(A+3).. ; true (skip the loop's jump) when the first result is nil. */
    static boolean TFORLOOP(KahluaThread t, LuaCallFrame f, int pc, int a, int c, Object[] ic, int slot) {
        f.pc = pc + 1;
        se.krka.kahlua.vm.Coroutine cor = f.coroutine;
        Object[] st = cor.objectStack;
        int base = f.localBase;
        Object fun = st[base + a];
        if (fun instanceof LuaClosure callee && !f.canYield && !t.reset) {
            int cfTop = (int) B.COR_CF_TOP.get(cor);
            LuaCallFrame[] cfs = (LuaCallFrame[]) B.COR_CF_STACK.get(cor);
            Prototype cp = callee.prototype;
            int returnBase = base + a + 3;
            int calleeBase = returnBase + 1;
            int calleeEnd = calleeBase + cp.maxStacksize;
            if (!cp.isVararg && cfTop <= 64 && cfTop + 1 < cfs.length && calleeEnd < st.length) {
                LuaJitCompiled sub;
                if (ic[slot] == cp) sub = (LuaJitCompiled) ic[slot + 1];
                else {
                    sub = LuaJit.compiledFast(cp);
                    if (sub != null) { ic[slot] = cp; ic[slot + 1] = sub; }
                }
                if (sub != null) {
                    st[returnBase] = callee;
                    st[calleeBase] = st[base + a + 1];
                    st[calleeBase + 1] = st[base + a + 2];
                    int oldTop = (int) B.COR_TOP.get(cor);
                    int clearStart = calleeBase + Math.min(cp.numParams, 2);
                    int clearEnd = Math.max(oldTop, calleeBase + 3);
                    for (int k = clearStart; k < clearEnd; k++) st[k] = null;
                    LuaCallFrame cf = cfs[cfTop];
                    if (cf == null) cfs[cfTop] = cf = new LuaCallFrame(cor);
                    cf.closure = callee;
                    cf.javaFunction = null;
                    cf.localBase = calleeBase;
                    B.CF_RET_BASE.set(cf, returnBase);
                    cf.nArguments = 2;
                    B.CF_FROM_LUA.set(cf, false);
                    LuaJit.F.RESTORE_TOP.set(cf, false);   // see CALL
                    cf.canYield = false;
                    cf.pc = 0;
                    B.COR_CF_TOP.set(cor, cfTop + 1);
                    B.COR_TOP.set(cor, calleeEnd);
                    sub.run(t, cf);
                    int[] code = cf.closure.prototype.code;
                    int cpc = cf.pc;
                    if (!t.reset && cpc >= 0 && cpc < code.length && (code[cpc] & 63) == 30) {
                        int w = code[cpc];
                        int ra = (w >>> 6) & 255;
                        int rb = ((w >>> 23) & 511) - 1;
                        if (!((java.util.ArrayList<?>) B.COR_LIVE_UV.get(cor)).isEmpty()) cor.closeUpvalues(calleeBase);
                        int curTop = (int) B.COR_TOP.get(cor);
                        if (rb == -1) rb = curTop - calleeBase - ra;
                        Object[] cur = cor.objectStack;
                        if (rb == 1) cur[returnBase] = cur[calleeBase + ra];
                        else if (rb == 2) { cur[returnBase] = cur[calleeBase + ra]; cur[returnBase + 1] = cur[calleeBase + ra + 1]; }
                        else if (rb > 0) System.arraycopy(cur, calleeBase + ra, cur, returnBase, rb);
                        int rEnd = returnBase + rb;
                        for (int k = rEnd; k < curTop; k++) cur[k] = null;
                        B.COR_CF_TOP.set(cor, cfTop);
                        int clearFrom = returnBase + c;
                        for (int k = clearFrom; k < rEnd; k++) cur[k] = null;
                        int nextTop = base + f.closure.prototype.maxStacksize;
                        if (nextTop > cur.length) cor.setTop(nextTop);
                        else B.COR_TOP.set(cor, nextTop);
                        Object v = cur[returnBase];
                        if (v != null) { cur[base + a + 2] = v; return false; }
                        return true;
                    }
                    callFinishSlow(t, f, cor, base, 0);
                    f.clearFromIndex(a + 3 + c);
                    f.setPrototypeStacksize();
                    Object v = f.get(a + 3);
                    if (v != null) { f.set(a + 2, v); return false; }
                    return true;
                }
            }
        }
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
        Object[] st = f.coroutine.objectStack; int idx0 = f.localBase + a;
        Object o0 = st[idx0], o2 = st[idx0 + 2];
        double init = o0 instanceof Double d ? d : KahluaUtil.fromDouble(o0);
        double step = o2 instanceof Double d ? d : KahluaUtil.fromDouble(o2);
        st[idx0] = KahluaUtil.toDouble(init - step);
    }

    /** True: jump back by sBx (the compiler emits it). */
    static boolean FORLOOP(LuaCallFrame f, int pc, int a) {
        f.pc = pc + 1;
        Object[] st = f.coroutine.objectStack; int idx0 = f.localBase + a;
        Object o0 = st[idx0], o1 = st[idx0 + 1], o2 = st[idx0 + 2];
        double idx = o0 instanceof Double d ? d : KahluaUtil.fromDouble(o0);
        double limit = o1 instanceof Double d ? d : KahluaUtil.fromDouble(o1);
        double step = o2 instanceof Double d ? d : KahluaUtil.fromDouble(o2);
        idx += step;
        Double nv = KahluaUtil.toDouble(idx);
        st[idx0] = nv;
        if (step > 0 ? idx <= limit : idx >= limit) {
            st[idx0 + 3] = nv;
            return true;
        }
        f.clearFromIndex(a);
        return false;
    }
}
