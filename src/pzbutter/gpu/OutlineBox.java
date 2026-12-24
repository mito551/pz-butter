package pzbutter;

import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import zombie.core.Core;
import zombie.core.opengl.VBORenderer;

/**
 * outlineBox (C-421): the outline around an aimed-at character is made by three draws over the whole screen (widen sideways, widen up and down, put it
 * on the picture). Here they cover only the outlined characters: a box around each, wide enough for long weapons and lying bodies, is
 * projected with the camera it is drawn with. When anything else has an outline in the same colour (an object, an item) the draws cover the screen
 * as before. Render thread only.
 */
public final class OutlineBox {
    private OutlineBox() {}

    static final String OUTLINES = "zombie/core/skinnedmodel/model/ModelOutlines", SLOT = "zombie/core/skinnedmodel/model/ModelSlotRenderData";
    private static final String VBO = "zombie/core/opengl/VBORenderer", QUAD = "(FFFFFFFFFFFFF)V";
    /** The box in the model's own units (a character is about one high). */
    private static final Vector3f LOW = new Vector3f(-2f, -1.5f, -2f), HIGH = new Vector3f(2f, 3f, 2f);
    /** The outline shaders read two pixels to each side; two more for the filtering and rounding. */
    private static final float MARGIN = 4f;

    private static final Matrix4f MVP = new Matrix4f();
    private static final Vector3f A = new Vector3f(), B = new Vector3f();
    /** Outlines begun and characters boxed since the last reset: equal when the boxes hold everything. The box: -1..1 over the view, y up. */
    static int begun, boxed;
    static float left, bottom, right, top;

    public static void reset() {
        begun = boxed = 0;
        left = bottom = Float.POSITIVE_INFINITY;
        right = top = Float.NEGATIVE_INFINITY;
    }

    public static void begun() { begun++; }

    /** A character's outline is about to be drawn: its camera is in place. */
    public static void add() {
        try { add(Core.getInstance().projectionMatrixStack.peek(), Core.getInstance().modelViewMatrixStack.peek()); }
        catch (Throwable t) { boxed = Integer.MIN_VALUE; }   // never equal again before the reset: the whole screen
    }

    static void add(Matrix4f projection, Matrix4f modelView) {
        projection.mul(modelView, MVP).transformAab(LOW, HIGH, A, B);
        left = Math.min(left, A.x); right = Math.max(right, B.x);
        bottom = Math.min(bottom, A.y); top = Math.max(top, B.y);
        boxed++;
    }

    /** The game's quad over the view, cut to the box. */
    public static void quad(VBORenderer vbo, float x0, float y0, float u0, float v0, float x1, float y1, float u1, float v1, float z, float r, float g, float b, float a) {
        float[] q = cut(x0, y0, u0, v0, x1, y1, u1, v1);
        vbo.addQuad(q[0], q[1], q[2], q[3], q[4], q[5], q[6], q[7], z, r, g, b, a);
    }

    private static final float[] CUT = new float[8];

    /** x0 y0 (top left) u0 v0 x1 y1 u1 v1 cut to the box; as they are when the box does not hold everything. */
    static float[] cut(float x0, float y0, float u0, float v0, float x1, float y1, float u1, float v1) {
        float cx0 = x0, cx1 = x1, cy0 = y0, cy1 = y1, w = x1 - x0, h = y1 - y0;
        if (begun > 0 && begun == boxed) {
            cx0 = from(x0, x1, x0 + (left + 1) / 2 * w); cx1 = to(x0, x1, x0 + (right + 1) / 2 * w);
            cy0 = from(y0, y1, y0 + (1 - top) / 2 * h); cy1 = to(y0, y1, y0 + (1 - bottom) / 2 * h);
        }
        CUT[0] = cx0; CUT[1] = cy0; CUT[2] = u0 + (cx0 - x0) / w * (u1 - u0); CUT[3] = v0 + (cy0 - y0) / h * (v1 - v0);
        CUT[4] = cx1; CUT[5] = cy1; CUT[6] = u0 + (cx1 - x0) / w * (u1 - u0); CUT[7] = v0 + (cy1 - y0) / h * (v1 - v0);
        return CUT;
    }

    /** An edge of the box on a whole pixel with the margin, kept inside the view. */
    static float from(float lo, float hi, float v) { return Math.clamp((float) Math.floor(v) - MARGIN, lo, hi); }
    static float to(float lo, float hi, float v) { return Math.clamp((float) Math.ceil(v) + MARGIN, lo, hi); }

    private static final ClassDesc SELF = ClassDesc.of("pzbutter.OutlineBox");
    private static final MethodTypeDesc VOID = MethodTypeDesc.of(ConstantDescs.CD_void);

    /** ModelOutlines: count what begins, start over after each colour, and cut the quads. */
    static byte[] outlines(byte[] bytes, ClassLoader loader) {
        if (calls(bytes)) return Miss.because("OutlineBox.outlines: already rewritten");
        byte[] out = Edit.in(bytes, loader, OUTLINES, "beginRenderOutline", Edit.at(2, op(Opcode.IRETURN), (cb, e, _) -> cb.invokestatic(SELF, "begun", VOID).with(e)));
        out = Edit.in(out, loader, OUTLINES, "startFrame", Edit.start(cb -> cb.invokestatic(SELF, "reset", VOID)));
        out = Edit.in(out, loader, OUTLINES, "endFrame", Edit.at(Edit.atLeast(1), op(Opcode.RETURN), (cb, e, _) -> cb.invokestatic(SELF, "reset", VOID).with(e)));
        return Edit.in(out, loader, OUTLINES, "renderTexture", Edit.at(1, Edit.call(VBO, "addQuad", QUAD),
            (cb, _, _) -> cb.invokestatic(SELF, "quad", MethodTypeDesc.ofDescriptor("(L" + VBO + ";" + QUAD.substring(1)))));
    }

    /** ModelSlotRenderData: box the character once its camera is set. */
    static byte[] slot(byte[] bytes, ClassLoader loader) {
        if (calls(bytes)) return Miss.because("OutlineBox.slot: already rewritten");
        return Edit.in(bytes, loader, SLOT, "performRenderCharacterOutline(ZLzombie/core/textures/ColorInfo;Z)V",
            Edit.at(1, Edit.call(null, "CharacterModelCameraBegin", null), (cb, e, _) -> cb.with(e).invokestatic(SELF, "add", VOID)));
    }

    private static Edit.Spot op(Opcode o) {
        return new Edit.Spot(o.name(), e -> e instanceof java.lang.classfile.instruction.ReturnInstruction r && r.opcode() == o);
    }

    private static boolean calls(byte[] bytes) {
        for (var e : java.lang.classfile.ClassFile.of().parse(bytes).constantPool())
            if (e instanceof java.lang.classfile.constantpool.ClassEntry c && c.asInternalName().equals("pzbutter/OutlineBox")) return true;
        return false;
    }
}
