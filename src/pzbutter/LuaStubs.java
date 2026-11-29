package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * luaJavaFastStubs (Plan 33 G3 Beat): for one Lua-exposed method, a hidden class that reads the arguments straight off the Lua stack,
 * unboxes each Double into the primitive parameter (the conversion the invoker's manager was probed to agree with) and calls the method with
 * a direct invoke, so C2 inlines the target and nothing is boxed twice. Anything the stock code would convert, reject or report makes the
 * stub return {@link #FALL} before the method is called. Only public methods of public, loader-visible classes get one.
 */
public final class LuaStubs {
    private LuaStubs() {}

    /** The stub's answer when stock must run the call. */
    public static final Object FALL = new Object();

    public interface Stub { Object call(Object recv, se.krka.kahlua.vm.LuaCallFrame f, int off) throws Throwable; }

    private static final ClassDesc CD_LCF = ClassDesc.of("se.krka.kahlua.vm.LuaCallFrame"), CD_DOUBLE = ClassDesc.of("java.lang.Double"),
        CD_BOOLEAN = ClassDesc.of("java.lang.Boolean"), CD_SELF = ClassDesc.of("pzbutter.LuaStubs"), CD_GEN = ClassDesc.of("pzbutter.LuaStubGen");

    private static boolean visible(Class<?> c) {
        if (c.isPrimitive()) return true;
        if (c.isArray()) return false;
        for (Class<?> k = c; k != null; k = k.getEnclosingClass()) if (!Modifier.isPublic(k.getModifiers())) return false;
        try { return Class.forName(c.getName(), false, LuaStubs.class.getClassLoader()) == c; } catch (Throwable t) { return false; }
    }

    private static ClassDesc desc(Class<?> c) { return ClassDesc.ofDescriptor(c.descriptorString()); }

    /**
     * The stub for m, or null (not public or not visible, a parameter shape that is not covered). rounding[i] is the probed conversion of a
     * numeric parameter i: 0 = the Java cast, 1 = Math.round; -1 for a non-numeric one. A numeric parameter with no probed conversion
     * (idx -2) makes the whole method uncovered.
     */
    public static Stub build(Method m, int[] rounding) {
        try {
            Class<?>[] pt = m.getParameterTypes();
            if (!Modifier.isPublic(m.getModifiers()) || !visible(m.getDeclaringClass()) || pt.length != rounding.length) return null;
            for (Class<?> t : pt) if (!visible(t)) return null;
            boolean stat = Modifier.isStatic(m.getModifiers()), itf = m.getDeclaringClass().isInterface();
            ClassDesc decl = desc(m.getDeclaringClass());
            MethodTypeDesc target = MethodTypeDesc.of(desc(m.getReturnType()), java.util.Arrays.stream(pt).map(LuaStubs::desc).toList());
            byte[] bytes = ClassFile.of().build(CD_GEN, cb -> {
                cb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SYNTHETIC);
                cb.withInterfaceSymbols(ClassDesc.of("pzbutter.LuaStubs$Stub"));
                cb.withMethodBody(ConstantDescs.INIT_NAME, ConstantDescs.MTD_void, ClassFile.ACC_PUBLIC,
                    c -> c.aload(0).invokespecial(ConstantDescs.CD_Object, ConstantDescs.INIT_NAME, ConstantDescs.MTD_void).return_());
                cb.withMethodBody("call", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object, CD_LCF, ConstantDescs.CD_int),
                    ClassFile.ACC_PUBLIC, c -> body(c, m, pt, rounding, stat, itf, decl, target));
            });
            Class<?> k = MethodHandles.lookup().defineHiddenClass(bytes, true).lookupClass();
            return (Stub) k.getDeclaredConstructor().newInstance();
        } catch (Throwable t) {
            return null;
        }
    }

    private static void body(CodeBuilder c, Method m, Class<?>[] pt, int[] rounding, boolean stat, boolean itf, ClassDesc decl, MethodTypeDesc target) {
        Label fall = c.newLabel();
        int next = 4;
        int[] raw = new int[pt.length], typed = new int[pt.length];
        for (int i = 0; i < pt.length; i++) { raw[i] = next++; typed[i] = -1; if (pt[i].isPrimitive()) { typed[i] = next; next += (pt[i] == long.class || pt[i] == double.class) ? 2 : 1; } }
        if (!stat) c.aload(1).instanceOf(decl).ifeq(fall);
        for (int i = 0; i < pt.length; i++) {
            c.aload(2).iload(3);
            if (i > 0) c.loadConstant(i).iadd();
            c.invokevirtual(CD_LCF, "get", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_int)).astore(raw[i]);
            Class<?> t = pt[i];
            if (t == boolean.class) {
                c.aload(raw[i]).instanceOf(CD_BOOLEAN).ifeq(fall).aload(raw[i]).checkcast(CD_BOOLEAN)
                    .invokevirtual(CD_BOOLEAN, "booleanValue", MethodTypeDesc.of(ConstantDescs.CD_boolean)).istore(typed[i]);
            } else if (t.isPrimitive()) {
                c.aload(raw[i]).instanceOf(CD_DOUBLE).ifeq(fall).aload(raw[i]).checkcast(CD_DOUBLE)
                    .invokevirtual(CD_DOUBLE, "doubleValue", MethodTypeDesc.of(ConstantDescs.CD_double));
                convert(c, t, rounding[i]);
                c.storeLocal(TypeKind.fromDescriptor(t.descriptorString()).asLoadable(), typed[i]);
            } else {
                Label ok = c.newLabel();
                c.aload(raw[i]).ifnull(ok).aload(raw[i]).instanceOf(desc(t)).ifeq(fall).labelBinding(ok);
            }
        }
        if (!stat) c.aload(1).checkcast(decl);
        for (int i = 0; i < pt.length; i++) {
            if (pt[i].isPrimitive()) c.loadLocal(TypeKind.fromDescriptor(pt[i].descriptorString()).asLoadable(), typed[i]);
            else c.aload(raw[i]).checkcast(desc(pt[i]));
        }
        if (stat) c.invokestatic(decl, m.getName(), target, itf);
        else if (itf) c.invokeinterface(decl, m.getName(), target);
        else c.invokevirtual(decl, m.getName(), target);
        Class<?> r = m.getReturnType();
        if (r == void.class) c.aconst_null();
        else if (r.isPrimitive()) {
            ClassDesc box = desc(wrapper(r));
            c.invokestatic(box, "valueOf", MethodTypeDesc.of(box, desc(r)));
        }
        c.areturn();
        c.labelBinding(fall).getstatic(CD_SELF, "FALL", ConstantDescs.CD_Object).areturn();
    }

    /** The double on the stack becomes t, the way LuaFastCall.candidates does it. */
    private static void convert(CodeBuilder c, Class<?> t, int mode) {
        MethodTypeDesc round = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_double);
        ClassDesc math = ClassDesc.of("java.lang.Math");
        if (t == double.class) return;
        if (t == float.class) { c.d2f(); return; }
        if (t == long.class) { if (mode == 1) c.invokestatic(math, "round", round); else c.d2l(); return; }
        if (t == int.class) { if (mode == 1) c.invokestatic(math, "round", round).l2i(); else c.d2i(); return; }
        if (mode == 1) c.d2l().l2i(); else c.d2i();       // short, byte: (short)(long) / (short)(int) cast chains
        if (t == short.class) c.i2s(); else c.i2b();
    }

    private static Class<?> wrapper(Class<?> p) {
        if (p == int.class) return Integer.class;
        if (p == long.class) return Long.class;
        if (p == double.class) return Double.class;
        if (p == float.class) return Float.class;
        if (p == boolean.class) return Boolean.class;
        if (p == short.class) return Short.class;
        if (p == byte.class) return Byte.class;
        return Character.class;
    }
}
