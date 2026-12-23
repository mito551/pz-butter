package pzbutter;

import java.nio.FloatBuffer;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import org.lwjgl.system.MemoryUtil;

/**
 * uniformScratch (audit R-14, the buffer part): an array of vectors or matrices for a shader is copied into native memory that is
 * allocated for it and freed right after the upload. The copy goes into one buffer that stays and grows when needed. Same values,
 * same uploads; reading uniforms back at a shader's start keeps its own memory.
 */
@On(Threads.Kind.ANY)
public final class UniformScratch {
    private UniformScratch() {}

    static final String CLS = "zombie/core/rendering/ShaderParameter";
    private static FloatBuffer buffer;   // render thread only

    /** MemoryUtil.memAllocFloat(floats) for StoreVectors and StoreMatrices. Public: the rewritten class calls it. */
    public static FloatBuffer floats(int floats) {
        Threads.assertRender("uniformScratch floats");
        FloatBuffer b = buffer;
        if (b == null || b.capacity() < floats) {
            if (b != null) MemoryUtil.memFree(b);
            buffer = b = MemoryUtil.memAllocFloat(Math.max(floats, 1024));
        }
        return b.clear().limit(floats);
    }

    /** MemoryUtil.memFree after the upload: the buffer stays. */
    public static void kept(FloatBuffer b) {}

    private static boolean is(CodeElement e, String name, String type) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("org/lwjgl/system/MemoryUtil") && i.name().equalsString(name) && i.type().equalsString(type);
    }
    private static boolean isAlloc(CodeElement e) { return is(e, "memAllocFloat", "(I)Ljava/nio/FloatBuffer;"); }
    private static boolean isFree(CodeElement e) { return is(e, "memFree", "(Ljava/nio/FloatBuffer;)V"); }
    private static boolean stores(MethodModel m) { return m.methodName().equalsString("StoreVectors") || m.methodName().equalsString("StoreMatrices"); }
    private static boolean pushes(MethodModel m) { return m.methodName().equalsString("PushUniform"); }

    /** Null unless StoreVectors and StoreMatrices allocate once each, are used by PushUniform only, and it frees what each gave it. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("UniformScratch.rewrite: another class");
        int allocs = 0, frees = 0, uses = 0, others = 0;
        for (MethodModel x : m.methods()) if (x.code().isPresent()) for (CodeElement e : x.code().get().elementList()) {
            if (stores(x) && isAlloc(e)) allocs++;
            if (pushes(x) && isFree(e)) frees++;
            if (e instanceof InvokeInstruction i && (i.name().equalsString("StoreVectors") || i.name().equalsString("StoreMatrices"))) { if (pushes(x)) uses++; else others++; }
        }
        if (allocs != 2 || uses == 0 || frees != uses || others != 0) return Miss.because("UniformScratch.rewrite: " + allocs + " allocations, " + uses + " uses, " + frees + " frees, " + others + " other uses");
        ClassDesc me = ClassDesc.of("pzbutter.UniformScratch"), floats = ClassDesc.of("java.nio.FloatBuffer");
        return Rewrites.apply(m, loader, x -> stores(x) || pushes(x), (cb, e) -> {
            if (isAlloc(e)) cb.invokestatic(me, "floats", MethodTypeDesc.of(floats, ConstantDescs.CD_int));
            else if (isFree(e)) cb.invokestatic(me, "kept", MethodTypeDesc.of(ConstantDescs.CD_void, floats));
            else cb.with(e);
        });
    }
}
