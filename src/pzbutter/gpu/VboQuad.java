package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.util.Collections;

import zombie.core.opengl.VBORenderer;

/**
 * vboQuadFast (Plan 33 D7): VBORenderer's 24-float addQuad, outside line and triangle runs, is four addElement calls; each
 * looks up the run twice, tests for a full buffer and reads and moves the write position. Here the four vertices are written
 * with one room test, one position move and one vertex count update, leaving the same bytes. A quad that does not fit (the
 * game would flush) and every other run mode go the stock way.
 */
@On(Threads.Kind.ANY)
public final class VboQuad {
    private VboQuad() {}

    static final Guard guard = new Guard("vboQuadFast");
    static final String CLASS = "zombie/core/opengl/VBORenderer";
    private static final String DESC = "(" + "F".repeat(24) + ")V";

    private static final class Fields {
        static final VarHandle ELEMENTS, INDICES, SIZE, COUNT, VERTEX, COLOR, UV1, DX, DY, DZ, MODE, VERTICES;
        static final MethodHandle RUN;

        static {
            try {
                var l = Game.lookup(VBORenderer.class);
                ELEMENTS = l.findVarHandle(VBORenderer.class, "elements", ByteBuffer.class);
                INDICES = l.findVarHandle(VBORenderer.class, "indices", ByteBuffer.class);
                SIZE = l.findVarHandle(VBORenderer.class, "elementSize", int.class);
                COUNT = l.findVarHandle(VBORenderer.class, "numElements", int.class);
                VERTEX = l.findVarHandle(VBORenderer.class, "vertexOffset", int.class);
                COLOR = l.findVarHandle(VBORenderer.class, "colorOffset", int.class);
                UV1 = l.findVarHandle(VBORenderer.class, "uv1Offset", int.class);
                DX = l.findVarHandle(VBORenderer.class, "dx", float.class);
                DY = l.findVarHandle(VBORenderer.class, "dy", float.class);
                DZ = l.findVarHandle(VBORenderer.class, "dz", float.class);
                Class<?> run = Class.forName("zombie.core.opengl.VBORenderer$Run", false, VBORenderer.class.getClassLoader());
                var r = Game.lookup(run);
                MODE = r.findVarHandle(run, "mode", int.class);
                VERTICES = r.findVarHandle(run, "vertexCount", int.class);
                RUN = l.findVirtual(VBORenderer.class, "currentRun", MethodType.methodType(run)).asType(MethodType.methodType(Object.class, VBORenderer.class));
            } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        }
    }

    /** True: the quad is written. False: nothing was touched, and the game's method goes on. */
    public static boolean write(Object renderer, float x0, float y0, float z0, float u0, float v0, float x1, float y1, float z1, float u1, float v1,
                                float x2, float y2, float z2, float u2, float v2, float x3, float y3, float z3, float u3, float v3,
                                float r, float g, float b, float a) {
        if (!guard.on) return false;
        try {
            VBORenderer self = (VBORenderer) renderer;
            ByteBuffer elements = (ByteBuffer) Fields.ELEMENTS.get(self), indices = (ByteBuffer) Fields.INDICES.get(self);
            if (elements == null || indices == null) return false;
            Object run = (Object) Fields.RUN.invokeExact(self);
            int mode = (int) Fields.MODE.get(run);
            if (mode == 1 || mode == 4) return false;
            int size = (int) Fields.SIZE.get(self), pos = elements.position();
            if (pos + 4 * size > size * (int) Fields.COUNT.get(self) || indices.remaining() < 8) return false;
            int vertex = (int) Fields.VERTEX.get(self), color = (int) Fields.COLOR.get(self), uv = (int) Fields.UV1.get(self);
            float dx = (float) Fields.DX.get(self), dy = (float) Fields.DY.get(self), dz = (float) Fields.DZ.get(self);
            int first = pos / size, at = indices.position();
            for (int i = 0; i < 4; i++) indices.putShort(at + 2 * i, (short) (first + i));
            indices.position(at + 8);
            put(elements, pos, vertex, color, uv, dx + x0, dy + y0, dz + z0, u0, v0, r, g, b, a);
            put(elements, pos + size, vertex, color, uv, dx + x1, dy + y1, dz + z1, u1, v1, r, g, b, a);
            put(elements, pos + 2 * size, vertex, color, uv, dx + x2, dy + y2, dz + z2, u2, v2, r, g, b, a);
            put(elements, pos + 3 * size, vertex, color, uv, dx + x3, dy + y3, dz + z3, u3, v3, r, g, b, a);
            elements.position(pos + 4 * size);
            Fields.VERTICES.set(run, (int) Fields.VERTICES.get(run) + 4);
            return true;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    /** One vertex in the game's order (position, colour, first UV); an offset of -1 is an attribute the format lacks. */
    private static void put(ByteBuffer e, int base, int vertex, int color, int uv, float x, float y, float z, float u, float v, float r, float g, float b, float a) {
        if (vertex != -1) { int i = base + vertex; e.putFloat(i, x); e.putFloat(i + 4, y); e.putFloat(i + 8, z); }
        if (color != -1) { int i = base + color; e.putFloat(i, r); e.putFloat(i + 4, g); e.putFloat(i + 8, b); e.putFloat(i + 12, a); }
        if (uv != -1) { int i = base + uv; e.putFloat(i, u); e.putFloat(i + 4, v); }
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CLASS)) return pzbutter.Miss.because("VboQuad.rewrite: !m.thisClass().asInternalName().equals(CLASS)");
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("addQuad") && x.methodType().equalsString(DESC))) return pzbutter.Miss.because("VboQuad.rewrite: m.methods().stream().noneMatch(x -> x.methodName().equalsString(\"addQuad\") && x.methodType");
        guard.arm();   // the rewrite runs only when the key is on
        var floats = Collections.nCopies(24, ConstantDescs.CD_float);
        var params = new java.util.ArrayList<ClassDesc>(floats);
        params.add(0, ConstantDescs.CD_Object);
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethods(
            x -> x.methodName().equalsString("addQuad") && x.methodType().equalsString(DESC), (mb, me) -> {
                if (me instanceof java.lang.classfile.CodeModel code) mb.transformCode(code, new CodeTransform() {
                    @Override public void atStart(CodeBuilder cb) {
                        var stock = cb.newLabel();
                        cb.aload(0);
                        for (int slot = 1; slot <= 24; slot++) cb.fload(slot);
                        cb.invokestatic(ClassDesc.of("pzbutter.VboQuad"), "write", MethodTypeDesc.of(ConstantDescs.CD_boolean, params))
                            .ifeq(stock).return_().labelBinding(stock);
                    }

                    @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
                });
                else mb.with(me);
            }));
    }
}
