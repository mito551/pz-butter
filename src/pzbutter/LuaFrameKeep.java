package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import se.krka.kahlua.vm.Coroutine;
import se.krka.kahlua.vm.LuaCallFrame;
import se.krka.kahlua.vm.Prototype;
import zombie.Lua.LuaManager;
import zombie.core.Core;

/**
 * luaFrameKeep (F-015): on every Lua RETURN, Coroutine.setCallFrameStackTop calls callFrameStackClear, which nulls the popped frames'
 * closure and javaFunction. Nothing reads a frame above callFrameTop (stack traces, getParent*, stackCopy all stop at the top), and
 * pushNewCallFrame's LuaCallFrame.setup writes both fields again before the frame is used, so the nulling only frees those two objects
 * for the GC sooner. This empties callFrameStackClear and optimizes Coroutine's call-frame/stack hot paths:
 * - setCallFrameStackTop: skips callFrameStackClear and guards ensureCallFrameStackSize inline
 * - pushNewCallFrame / popCallFrame: inline fast path without chaining setCallFrameStackTop -> currentCallFrame -> isDead
 * - setTop: guards ensureStacksize inline and hoists objectStack load out of the nulling loop
 * - stackCopy: checks Core.debug before getParentNoAssert(1) and outlines debug handling so stackCopy inlines into luaMainloop.
 * ponytail: retention is bounded by the deepest call stack each live coroutine reached (one closure per frame slot).
 */
public final class LuaFrameKeep {
    private LuaFrameKeep() {}

    static final String COROUTINE = "se/krka/kahlua/vm/Coroutine", FRAME = "se/krka/kahlua/vm/LuaCallFrame";
    private static final ClassDesc CD_CO = ClassDesc.of("se.krka.kahlua.vm.Coroutine");
    private static final ClassDesc CD_FRAME = ClassDesc.of("se.krka.kahlua.vm.LuaCallFrame");
    private static final ClassDesc CD_FRAME_ARR = CD_FRAME.arrayType();
    private static final ClassDesc CD_OBJ_ARR = ConstantDescs.CD_Object.arrayType();
    private static final ClassDesc CD_CLOSURE = ClassDesc.of("se.krka.kahlua.vm.LuaClosure");
    private static final ClassDesc CD_JFN = ClassDesc.of("se.krka.kahlua.vm.JavaFunction");
    private static final ClassDesc CD_RTEX = ClassDesc.of("java.lang.RuntimeException");
    private static final ClassDesc CD_CORE = ClassDesc.of("zombie.core.Core");
    private static final ClassDesc CD_SELF = ClassDesc.of("pzbutter.LuaFrameKeep");

    /** Cold debug tail outlined from LuaCallFrame.setup so setup() shrinks from 234B to ~42B and inlines into pushNewCallFrame. */
    public static void setupDebug(LuaCallFrame f, int localBase, int nArguments) {
        f.localsAssigned = 0;
        if (!f.localVarToStackMap.isEmpty()) {
            f.localVarToStackMap.clear();
            f.localStackToVarMap.clear();
            f.localVarNames.clear();
        }
        if (f.closure != null && f.closure.prototype.locvarlines != null && f.getThread() == LuaManager.thread) {
            Prototype proto = f.closure.prototype;
            int line = proto.lines[0];
            int[] locvarlines = proto.locvarlines;
            String[] locvars = proto.locvars;
            for (int i = localBase; i < localBase + nArguments; i++) {
                while (f.localsAssigned < locvarlines.length && line > locvarlines[f.localsAssigned] && locvarlines[f.localsAssigned] != 0) {
                    f.localsAssigned++;
                }
                if (f.localsAssigned < locvarlines.length && locvarlines[f.localsAssigned] == line) {
                    int idx = f.localsAssigned++;
                    f.setLocalVarToStack(locvars[idx], i);
                }
            }
        }
    }

    /** Cold allocation helper for Coroutine.currentCallFrame so currentCallFrame shrinks to ~24 bytes and always inlines. */
    public static LuaCallFrame allocCallFrame(Coroutine co, LuaCallFrame[] stack, int idx) {
        LuaCallFrame f = new LuaCallFrame(co);
        stack[idx] = f;
        return f;
    }

    // int t = this.callFrameTop; if (t == 0) return null; LuaCallFrame[] s = this.callFrameStack; LuaCallFrame f = s[t - 1];
    // return f != null ? f : allocCallFrame(this, s, t - 1);
    private static void emitCurrentCallFrame(CodeBuilder cb) {
        Label dead = cb.newLabel(), ok = cb.newLabel();
        cb.aload(0).getfield(CD_CO, "callFrameTop", ConstantDescs.CD_int).dup().ifeq(dead)
          .iconst_1().isub().istore(1)
          .aload(0).getfield(CD_CO, "callFrameStack", CD_FRAME_ARR).dup().astore(2)
          .iload(1).aaload().dup().ifnonnull(ok)
          .pop().aload(0).aload(2).iload(1)
          .invokestatic(CD_SELF, "allocCallFrame", MethodTypeDesc.of(CD_FRAME, CD_CO, CD_FRAME_ARR, ConstantDescs.CD_int))
          .labelBinding(ok).areturn()
          .labelBinding(dead).pop().aconst_null().areturn();
    }

    /** Fast LuaCallFrame.init(): avoids 3x closure.prototype reloads, skips stackClear when numParams > nArguments, outlines vararg case. */
    public static void initVararg(LuaCallFrame f, Prototype p) {
        int nArgs = f.nArguments;
        f.localBase += nArgs;
        f.setTop(p.maxStacksize);
        int toCopy = Math.min(nArgs, p.numParams);
        f.stackCopy(-nArgs, 0, toCopy);
    }

    private static final ClassDesc CD_PROTO = ClassDesc.of("se.krka.kahlua.vm.Prototype");

    private static void emitFrameInit(CodeBuilder cb) {
        Label done = cb.newLabel(), vararg = cb.newLabel(), loop = cb.newLabel();
        // local 1 = cl, local 2 = p, local 3 = numP, local 4 = nArgs, local 5 = base, local 6 = stack
        cb.aload(0).getfield(CD_FRAME, "closure", CD_CLOSURE).dup().astore(1).ifnull(done)
          .aload(0).iconst_0().putfield(CD_FRAME, "pc", ConstantDescs.CD_int)
          .aload(1).getfield(CD_CLOSURE, "prototype", CD_PROTO).dup().astore(2)
          .getfield(CD_PROTO, "isVararg", ConstantDescs.CD_boolean).ifne(vararg)
          .aload(0).aload(2).getfield(CD_PROTO, "maxStacksize", ConstantDescs.CD_int)
          .invokevirtual(CD_FRAME, "setTop", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int))
          .aload(2).getfield(CD_PROTO, "numParams", ConstantDescs.CD_int).istore(3)
          .aload(0).getfield(CD_FRAME, "nArguments", ConstantDescs.CD_int).istore(4)
          .iload(3).iload(4).if_icmpgt(done)
          .aload(0).getfield(CD_FRAME, "localBase", ConstantDescs.CD_int).istore(5)
          .aload(0).getfield(CD_FRAME, "coroutine", CD_CO).getfield(CD_CO, "objectStack", CD_OBJ_ARR).astore(6)
          .iload(3).iload(5).iadd().istore(3)
          .iload(4).iload(5).iadd().istore(4)
          .labelBinding(loop)
          .iload(3).iload(4).if_icmpgt(done)
          .aload(6).iload(3).aconst_null().aastore()
          .iinc(3, 1).goto_(loop)
          .labelBinding(vararg)
          .aload(0).aload(2).invokestatic(CD_SELF, "initVararg", MethodTypeDesc.of(ConstantDescs.CD_void, CD_FRAME, CD_PROTO))
          .labelBinding(done).return_();
    }

    /** Rewrites LuaCallFrame.setup (outlines 195B debug block), init (fast non-vararg path), and stackClear (hoists objectStack & localBase). */
    static byte[] rewriteFrame(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(FRAME)) return pzbutter.Miss.because("LuaFrameKeep.rewriteFrame: wrong class");
        String setupDesc = "(Lse/krka/kahlua/vm/LuaClosure;Lse/krka/kahlua/vm/JavaFunction;IIIZZ)V";
        if (Rewrites.method(m, "setup", setupDesc) == null) return pzbutter.Miss.because("LuaFrameKeep.rewriteFrame: setup missing");
        boolean hasClear = Rewrites.method(m, "stackClear", "(II)V") != null;
        boolean hasInit = Rewrites.method(m, "init", "()V") != null;
        ClassTransform ct = (cb, el) -> {
            if (el instanceof java.lang.classfile.MethodModel mm) {
                String n = mm.methodName().stringValue();
                String d = mm.methodType().stringValue();
                if (n.equals("setup") && d.equals(setupDesc)) {
                    cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(replaceWith(LuaFrameKeep::emitFrameSetup)));
                    return;
                }
                if (hasClear && n.equals("stackClear") && d.equals("(II)V")) {
                    cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(replaceWith(LuaFrameKeep::emitFrameStackClear)));
                    return;
                }
                if (hasInit && n.equals("init") && d.equals("()V")) {
                    cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(replaceWith(LuaFrameKeep::emitFrameInit)));
                    return;
                }
            }
            cb.with(el);
        };
        return FastTransform.classFile(loader).transformClass(m, ct);
    }

    private static void emitFrameSetup(CodeBuilder cb) {
        Label done = cb.newLabel();
        cb.aload(0).iload(3).putfield(CD_FRAME, "localBase", ConstantDescs.CD_int)
          .aload(0).iload(4).putfield(CD_FRAME, "returnBase", ConstantDescs.CD_int)
          .aload(0).iload(5).putfield(CD_FRAME, "nArguments", ConstantDescs.CD_int)
          .aload(0).iload(6).putfield(CD_FRAME, "fromLua", ConstantDescs.CD_boolean)
          .aload(0).iload(7).putfield(CD_FRAME, "canYield", ConstantDescs.CD_boolean)
          .aload(0).aload(1).putfield(CD_FRAME, "closure", CD_CLOSURE)
          .aload(0).aload(2).putfield(CD_FRAME, "javaFunction", CD_JFN)
          .getstatic(CD_CORE, "debug", ConstantDescs.CD_boolean).ifeq(done)
          .aload(0).iload(3).iload(5)
          .invokestatic(CD_SELF, "setupDebug", MethodTypeDesc.of(ConstantDescs.CD_void, CD_FRAME, ConstantDescs.CD_int, ConstantDescs.CD_int))
          .labelBinding(done)
          .return_();
    }

    // Object[] s = this.coroutine.objectStack; int base = this.localBase; for (int i = start + base, end = last + base; i <= end; i++) s[i] = null;
    private static void emitFrameStackClear(CodeBuilder cb) {
        Label loop = cb.newLabel(), done = cb.newLabel();
        cb.iload(1).iload(2).if_icmpgt(done)
          .aload(0).getfield(CD_FRAME, "coroutine", CD_CO).getfield(CD_CO, "objectStack", CD_OBJ_ARR).astore(3)
          .aload(0).getfield(CD_FRAME, "localBase", ConstantDescs.CD_int).dup().istore(4)
          .iload(1).iadd().istore(1)
          .iload(2).iload(4).iadd().istore(2)
          .labelBinding(loop)
          .iload(1).iload(2).if_icmpgt(done)
          .aload(3).iload(1).aconst_null().aastore()
          .iinc(1, 1)
          .goto_(loop)
          .labelBinding(done)
          .return_();
    }

    /** Cold debug tail outlined from Coroutine.stackCopy so the hot copy path stays tiny and inlines into luaMainloop. */
    public static void stackCopyDebug(Coroutine co, int dst, int len) {
        if (co.getThread() != LuaManager.thread) return;
        LuaCallFrame frame = co.getParentNoAssert(1);
        if (frame == null || frame.pc <= 0 || frame.closure == null) return;
        Prototype proto = frame.closure.prototype;
        int[] locvarlines = proto.locvarlines;
        if (locvarlines == null) return;
        int[] lines = proto.lines;
        String[] locvars = proto.locvars;
        int end = dst + len;
        for (int i = dst; i < end; i++) {
            int line = lines[frame.pc - 1];
            if (lines[frame.pc] == line) continue;
            while (frame.localsAssigned < locvarlines.length && line > locvarlines[frame.localsAssigned] && locvarlines[frame.localsAssigned] != 0) {
                frame.localsAssigned++;
            }
            if (frame.localsAssigned < locvarlines.length && locvarlines[frame.localsAssigned] == line) {
                int idx = frame.localsAssigned++;
                frame.setLocalVarToStack(locvars[idx], i);
            }
        }
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(COROUTINE)) return pzbutter.Miss.because("LuaFrameKeep.rewrite: !m.thisClass().asInternalName().equals(COROUTINE)");
        var mm = Rewrites.method(m, "callFrameStackClear", "(II)V");
        if (mm == null || mm.code().isEmpty()) return pzbutter.Miss.because("LuaFrameKeep.rewrite: mm == null || mm.code().isEmpty()");
        int nulls = 0;
        for (var e : mm.code().get().elementList()) {
            if (e instanceof InvokeInstruction) return pzbutter.Miss.because("LuaFrameKeep.rewrite: e instanceof InvokeInstruction");   // stock body calls nothing
            if (e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD) {
                String n = f.name().stringValue();
                if (!f.owner().asInternalName().equals(FRAME) || !(n.equals("closure") || n.equals("javaFunction"))) return pzbutter.Miss.because("LuaFrameKeep.rewrite: !f.owner().asInternalName().equals(FRAME) || !(n.equals(\"closure\") || n.equals(\"javaFuncti");
                nulls++;
            }
        }
        if (nulls != 2) return pzbutter.Miss.because("LuaFrameKeep.rewrite: nulls != 2");   // stock: closure = null, javaFunction = null; anything else is another shape

        boolean hasSetCfTop = Rewrites.method(m, "setCallFrameStackTop", "(I)V") != null;
        boolean hasPush = Rewrites.method(m, "pushNewCallFrame",
            "(Lse/krka/kahlua/vm/LuaClosure;Lse/krka/kahlua/vm/JavaFunction;IIIZZ)Lse/krka/kahlua/vm/LuaCallFrame;") != null;
        boolean hasPop = Rewrites.method(m, "popCallFrame", "()V") != null;
        boolean hasSetTop = Rewrites.method(m, "setTop", "(I)V") != null;
        boolean hasStackCopy = Rewrites.method(m, "stackCopy", "(III)V") != null;
        boolean hasCurFrame = Rewrites.method(m, "currentCallFrame", "()Lse/krka/kahlua/vm/LuaCallFrame;") != null;

        // Apply per-method body replacements cleanly in one ClassTransform pass
        ClassTransform ct = (classBuilder, element) -> {
            if (element instanceof java.lang.classfile.MethodModel method) {
                String name = method.methodName().stringValue();
                String desc = method.methodType().stringValue();
                if (name.equals("callFrameStackClear") && desc.equals("(II)V")) {
                    classBuilder.transformMethod(method, java.lang.classfile.MethodTransform.transformingCode(replaceWith(CodeBuilder::return_)));
                    return;
                }
                if (hasSetCfTop && name.equals("setCallFrameStackTop") && desc.equals("(I)V")) {
                    classBuilder.transformMethod(method, java.lang.classfile.MethodTransform.transformingCode(replaceWith(LuaFrameKeep::emitSetCallFrameStackTop)));
                    return;
                }
                if (hasPush && name.equals("pushNewCallFrame") && desc.equals("(Lse/krka/kahlua/vm/LuaClosure;Lse/krka/kahlua/vm/JavaFunction;IIIZZ)Lse/krka/kahlua/vm/LuaCallFrame;")) {
                    classBuilder.transformMethod(method, java.lang.classfile.MethodTransform.transformingCode(replaceWith(LuaFrameKeep::emitPushNewCallFrame)));
                    return;
                }
                if (hasPop && name.equals("popCallFrame") && desc.equals("()V")) {
                    classBuilder.transformMethod(method, java.lang.classfile.MethodTransform.transformingCode(replaceWith(LuaFrameKeep::emitPopCallFrame)));
                    return;
                }
                if (hasSetTop && name.equals("setTop") && desc.equals("(I)V")) {
                    classBuilder.transformMethod(method, java.lang.classfile.MethodTransform.transformingCode(replaceWith(LuaFrameKeep::emitSetTop)));
                    return;
                }
                if (hasStackCopy && name.equals("stackCopy") && desc.equals("(III)V")) {
                    classBuilder.transformMethod(method, java.lang.classfile.MethodTransform.transformingCode(replaceWith(LuaFrameKeep::emitStackCopy)));
                    return;
                }
                if (hasCurFrame && name.equals("currentCallFrame") && desc.equals("()Lse/krka/kahlua/vm/LuaCallFrame;")) {
                    classBuilder.transformMethod(method, java.lang.classfile.MethodTransform.transformingCode(replaceWith(LuaFrameKeep::emitCurrentCallFrame)));
                    return;
                }
            }
            classBuilder.with(element);
        };
        return FastTransform.classFile(loader).transformClass(m, ct);
    }

    private static CodeTransform replaceWith(java.util.function.Consumer<CodeBuilder> emit) {
        return new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { emit.accept(cb); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {}
        };
    }

    // if (newTop > this.callFrameTop && (newTop >= this.callFrameStack.length || newTop > 1000)) ensureCallFrameStackSize(newTop);
    // this.callFrameTop = newTop;
    private static void emitSetCallFrameStackTop(CodeBuilder cb) {
        Label set = cb.newLabel(), grow = cb.newLabel();
        cb.iload(1).aload(0).getfield(CD_CO, "callFrameTop", ConstantDescs.CD_int).if_icmple(set)
          .iload(1).aload(0).getfield(CD_CO, "callFrameStack", CD_FRAME_ARR).arraylength().if_icmpge(grow)
          .iload(1).sipush(1000).if_icmple(set)
          .labelBinding(grow)
          .aload(0).iload(1).invokespecial(CD_CO, "ensureCallFrameStackSize", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int))
          .labelBinding(set)
          .aload(0).iload(1).putfield(CD_CO, "callFrameTop", ConstantDescs.CD_int)
          .return_();
    }

    // Fast path for pushNewCallFrame(closure, javaFunction, localBase, returnBase, nArguments, fromLua, insideCoroutine)
    private static void emitPushNewCallFrame(CodeBuilder cb) {
        Label grow = cb.newLabel(), okSize = cb.newLabel(), haveFrame = cb.newLabel();
        // local 8 = t (old callFrameTop), local 9 = next (t + 1), local 10 = s (callFrameStack), local 11 = f (LuaCallFrame)
        cb.aload(0).getfield(CD_CO, "callFrameTop", ConstantDescs.CD_int).istore(8)
          .iload(8).iconst_1().iadd().istore(9)
          .aload(0).getfield(CD_CO, "callFrameStack", CD_FRAME_ARR).astore(10)
          .iload(9).aload(10).arraylength().if_icmpge(grow)
          .iload(9).sipush(1000).if_icmple(okSize)
          .labelBinding(grow)
          .aload(0).iload(9).invokespecial(CD_CO, "ensureCallFrameStackSize", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int))
          .aload(0).getfield(CD_CO, "callFrameStack", CD_FRAME_ARR).astore(10)
          .labelBinding(okSize)
          .aload(0).iload(9).putfield(CD_CO, "callFrameTop", ConstantDescs.CD_int)
          .aload(10).iload(8).aaload().astore(11)
          .aload(11).ifnonnull(haveFrame)
          .new_(CD_FRAME).dup().aload(0).invokespecial(CD_FRAME, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void, CD_CO)).astore(11)
          .aload(10).iload(8).aload(11).aastore()
          .labelBinding(haveFrame)
          .aload(11).aload(1).aload(2).iload(3).iload(4).iload(5).iload(6).iload(7)
          .invokevirtual(CD_FRAME, "setup", MethodTypeDesc.of(ConstantDescs.CD_void, CD_CLOSURE, CD_JFN,
              ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean))
          .aload(11).areturn();
    }

    // int t = this.callFrameTop; if (t == 0) throw new RuntimeException("Stack underflow"); this.callFrameTop = t - 1;
    private static void emitPopCallFrame(CodeBuilder cb) {
        Label ok = cb.newLabel();
        cb.aload(0).getfield(CD_CO, "callFrameTop", ConstantDescs.CD_int).dup().ifne(ok)
          .pop()
          .new_(CD_RTEX).dup().ldc("Stack underflow").invokespecial(CD_RTEX, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String))
          .athrow()
          .labelBinding(ok)
          .iconst_1().isub().aload(0).swap().putfield(CD_CO, "callFrameTop", ConstantDescs.CD_int)
          .return_();
    }

    // int t = this.top; if (t < newTop) { if (newTop >= s.length || newTop > 3000) ensureStacksize(newTop); }
    // else if (newTop < t) { Object[] s = this.objectStack; for (int i = newTop; i < t; i++) s[i] = null; }
    // this.top = newTop;
    private static void emitSetTop(CodeBuilder cb) {
        Label shrink = cb.newLabel(), grow = cb.newLabel(), loop = cb.newLabel(), done = cb.newLabel();
        // local 2 = t, local 3 = s, local 4 = i
        cb.aload(0).getfield(CD_CO, "top", ConstantDescs.CD_int).istore(2)
          .iload(2).iload(1).if_icmpge(shrink)
          .iload(1).aload(0).getfield(CD_CO, "objectStack", CD_OBJ_ARR).arraylength().if_icmpge(grow)
          .iload(1).sipush(3000).if_icmple(done)
          .labelBinding(grow)
          .aload(0).iload(1).invokespecial(CD_CO, "ensureStacksize", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int))
          .goto_(done)
          .labelBinding(shrink)
          .iload(1).iload(2).if_icmpge(done)
          .aload(0).getfield(CD_CO, "objectStack", CD_OBJ_ARR).astore(3)
          .iload(1).istore(4)
          .labelBinding(loop)
          .iload(4).iload(2).if_icmpge(done)
          .aload(3).iload(4).aconst_null().aastore()
          .iinc(4, 1)
          .goto_(loop)
          .labelBinding(done)
          .aload(0).iload(1).putfield(CD_CO, "top", ConstantDescs.CD_int)
          .return_();
    }

    // if (len > 0 && src != dst) { Object[] s = this.objectStack; System.arraycopy(s, src, s, dst, len); if (Core.debug) stackCopyDebug(this, dst, len); }
    private static void emitStackCopy(CodeBuilder cb) {
        Label done = cb.newLabel();
        cb.iload(3).ifle(done)
          .iload(1).iload(2).if_icmpeq(done)
          .aload(0).getfield(CD_CO, "objectStack", CD_OBJ_ARR).dup().astore(4)
          .iload(1).aload(4).iload(2).iload(3)
          .invokestatic(ClassDesc.of("java.lang.System"), "arraycopy",
              MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_int, ConstantDescs.CD_int))
          .getstatic(CD_CORE, "debug", ConstantDescs.CD_boolean).ifeq(done)
          .aload(0).iload(2).iload(3)
          .invokestatic(CD_SELF, "stackCopyDebug", MethodTypeDesc.of(ConstantDescs.CD_void, CD_CO, ConstantDescs.CD_int, ConstantDescs.CD_int))
          .labelBinding(done)
          .return_();
    }
}
