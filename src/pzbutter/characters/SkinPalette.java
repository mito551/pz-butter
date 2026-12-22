package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.FloatBuffer;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import org.lwjgl.util.vector.Matrix4f;

/**
 * skinPalettePrecompute (Plan 34 Z-SKIN, Parity). SkinPre's worker already computes a skin set's matrices; it now also copies them into a float[]
 * in the palette's layout (Matrix4f.store order), stamped with the set's version (injected pzb$ver, bumped by every checkBoneMap: the call every
 * recompute of the set makes). initMatrixPalette's per-matrix store loop becomes {@link #fill}: one bulk put when the set's version is still the
 * stamp (the matrices cannot have changed), else the stock loop's own stores. Same floats as stock.
 */
public final class SkinPalette {
    private SkinPalette() {}

    static final Guard guard = new Guard("skinPalettePrecompute");
    static final String SET = "zombie/core/skinnedmodel/animation/AnimationPlayer$SkinTransformData";
    static final String DATA = "zombie/core/skinnedmodel/advancedanimation/AnimatedModel$AnimatedModelInstanceRenderData";
    public static volatile boolean on;
    static long bulk, loops;

    record Entry(Object set, int ver, float[] palette) {}

    private static final Map<Matrix4f[], Entry> byArray = Collections.synchronizedMap(new WeakHashMap<>());
    private static VarHandle VER;

    /** The set class is package-private in the game (AnimationPlayer$SkinTransformData), so a public lookup cannot reach its public field: it threw IllegalAccessException and the key stayed off (C-195). */
    static void bind(Class<?> set) throws ReflectiveOperationException {
        VarHandle h = Game.field(set, "pzb$ver", int.class);
        if (h == null) throw new NoSuchFieldException(set.getName() + ".pzb$ver");
        VER = h;
    }

    static void init() {
        guard.on = Settings.enabled && Settings.flag("skinPalettePrecompute") && SkinPre.guard.on;
        on = false;
        byArray.clear();
        if (!guard.on) return;
        try {
            bind(Class.forName(SET.replace('/', '.'), false, zombie.core.skinnedmodel.animation.AnimationPlayer.class.getClassLoader()));
            on = true;
        } catch (Throwable t) { guard.on = false; Log.say("skinPalettePrecompute off: no usable version field on the set class: " + t); }
    }

    /** Worker, after a set was computed: keeps its matrices as palette floats when nothing recomputed it meanwhile. */
    static void store(Object set, Matrix4f[] ts) {
        if (!on || set == null || ts == null) return;
        try {
            int v0 = (int) VER.getVolatile(set);
            float[] pal = palette(ts);
            if ((int) VER.getVolatile(set) == v0) byArray.put(ts, new Entry(set, v0, pal));
        } catch (Throwable t) { guard.fail(t); }
    }

    /** The floats initMatrixPalette's loop would store: each matrix's store(FloatBuffer) order. */
    static float[] palette(Matrix4f[] ts) {
        FloatBuffer b = FloatBuffer.allocate(ts.length * 16);
        for (Matrix4f m : ts) m.store(b);
        return b.array();
    }

    /** In place of initMatrixPalette's loop: the buffer is cleared and positioned at 0; it must end holding the palette. */
    public static void fill(Matrix4f[] ts, FloatBuffer buf) {
        if (on) {
            try {
                Entry e = byArray.get(ts);
                if (e != null && e.palette.length == ts.length * 16 && (int) VER.getVolatile(e.set) == e.ver) { buf.put(e.palette); bulk++; return; }
            } catch (Throwable t) { guard.fail(t); }
        }
        loops++;
        for (Matrix4f m : ts) m.store(buf);
    }

    // ---- rewrites ----

    /** The set: a version field, bumped at the start of checkBoneMap. */
    static byte[] set(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(SET) || m.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$ver"))) return pzbutter.Miss.because("SkinPalette.set: !m.thisClass().asInternalName().equals(SET) || m.fields().stream().anyMatch(f -> f.fieldNa");
        ClassDesc self = ClassDesc.ofInternalName(SET);
        boolean[] found = new boolean[1];
        CodeTransform t = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                cb.aload(0).dup().getfield(self, "pzb$ver", ConstantDescs.CD_int).iconst_1().iadd().putfield(self, "pzb$ver", ConstantDescs.CD_int);
                found[0] = true;
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof MethodModel mm && mm.code().isPresent() && mm.methodName().equalsString("checkBoneMap")) { cb.transformMethod(mm, MethodTransform.transformingCode(t)); return; }
            cb.with(e);
        };
        ClassTransform field = ClassTransform.endHandler(cb -> cb.withField("pzb$ver", ConstantDescs.CD_int, ClassFile.ACC_PUBLIC | ClassFile.ACC_TRANSIENT | ClassFile.ACC_SYNTHETIC));
        byte[] out = FastTransform.classFile(loader).transformClass(m, body.andThen(field));
        return found[0] ? out : null;
    }

    /** initMatrixPalette: everything from the first Matrix4f.store loop to its exit label becomes SkinPalette.fill(transforms (local 2), matrixPalette). */
    static byte[] data(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(DATA)) return pzbutter.Miss.because("SkinPalette.data: !m.thisClass().asInternalName().equals(DATA)");
        MethodModel mm = m.methods().stream().filter(x -> x.methodName().equalsString("initMatrixPalette") && x.code().isPresent()).findFirst().orElse(null);
        if (mm == null) return pzbutter.Miss.because("SkinPalette.data: mm == null");
        var els = mm.code().get().elementList();
        int storeAt = -1;
        for (int i = 0; i < els.size(); i++)
            if (els.get(i) instanceof InvokeInstruction ii && ii.owner().asInternalName().equals("org/lwjgl/util/vector/Matrix4f") && ii.name().equalsString("store")) { storeAt = i; break; }
        if (storeAt < 0) return pzbutter.Miss.because("SkinPalette.data: storeAt < 0");
        // the loop's own bounds: the conditional branch before the store, and its target label after the backwards goto
        Label exit = null;
        int branchAt = -1;
        for (int i = storeAt; i >= 0; i--) if (els.get(i) instanceof BranchInstruction bi && bi.opcode() == java.lang.classfile.Opcode.IF_ICMPGE) { exit = bi.target(); branchAt = i; break; }
        if (exit == null) return pzbutter.Miss.because("SkinPalette.data: exit == null");
        int exitAt = -1;
        for (int i = storeAt; i < els.size(); i++) if (els.get(i) instanceof LabelTarget lt && lt.label() == exit) { exitAt = i; break; }
        if (exitAt < 0) return pzbutter.Miss.because("SkinPalette.data: exitAt < 0");
        // the loop starts at the iconst_0 / istore that precede its head label; the head label is the first LabelTarget before the branch
        int headAt = -1;
        for (int i = branchAt; i >= 0; i--) if (els.get(i) instanceof LabelTarget) { headAt = i; break; }
        if (headAt < 0) return pzbutter.Miss.because("SkinPalette.data: headAt < 0");
        int from = headAt, seen = 0;   // back over the two instructions that start the loop (iconst_0, istore)
        while (seen < 2 && from > 0) { from--; if (els.get(from) instanceof java.lang.classfile.Instruction) seen++; }
        if (seen < 2) return pzbutter.Miss.because("SkinPalette.data: seen < 2");
        final int fromF = from, exitF = exitAt;
        ClassDesc sp = ClassDesc.of("pzbutter.SkinPalette"), mat = ClassDesc.of("org.lwjgl.util.vector.Matrix4f"), fb = ClassDesc.of("java.nio.FloatBuffer"),
            self = ClassDesc.ofInternalName(DATA);
        CodeTransform t = new CodeTransform() {
            int idx = 0;
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                int i = idx++;
                if (i == fromF) {
                    cb.aload(2).aload(0).getfield(self, "matrixPalette", fb).invokestatic(sp, "fill", MethodTypeDesc.of(ConstantDescs.CD_void, mat.arrayType(), fb));
                }
                if (i >= fromF && i < exitF) return;   // the stock loop
                if (e instanceof java.lang.classfile.attribute.LocalVariableInfo || e instanceof java.lang.classfile.attribute.LocalVariableTypeInfo) return;   // debug ranges may name the dropped labels
                cb.with(e);
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof MethodModel m2 && m2.methodName().equalsString("initMatrixPalette") && m2.code().isPresent()) { cb.transformMethod(m2, MethodTransform.transformingCode(t)); return; }
            cb.with(e);
        };
        return FastTransform.classFile(loader).transformClass(m, body);
    }
}
