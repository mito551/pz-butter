package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * weatherFxAuto (Plan 38 T28, C-109 W-WFX; off, a visible trade-off): on GPU-bound frames the weather effects (rain, snow,
 * fog particles and their mask) are drawn into buffers of half the screen size and stretched back. R0 (42.22):
 * <ul><li>WeatherFxMask.checkFbos makes both buffers at Core.getScreenWidth/Height: those reads go through {@link #size};</li>
 * <li>both passes start with SpriteRenderer.glDoStartFrameFx(w, h), whose render-thread handler
 * (Core.DoStartFrameStuffSmartTextureFx -> DoStartFrameStuffInternal) builds the projection from w, h but the viewport and
 * scissor from the camera's screen rectangle: {@link #viewport} scales the last two right after it, so the projection stays
 * and everything lands at the scale;</li>
 * <li>drawFxLayered copies the mask with Texture.rendershader2(..., srcX, srcY, srcW, srcH, ...) in texture pixels:
 * {@link #blit} scales that rectangle; its composite to the screen takes texture coordinates from getWidthHW/getHeightHW:
 * {@link #hw} reports the full-size equivalent.</li></ul>
 * The switch rule is a {@link Ladder}: the last GPU frame time over the median frame time, once a second; 2 rungs (full,
 * half). Plan deviation: the whole frame's GPU time, not a timer query around this one pass.
 */
public final class WeatherFxScale {
    private WeatherFxScale() {}

    static final Guard guard = new Guard("weatherFxAuto");
    static final Ladder.Rules RULES = new Ladder.Rules(2, 0.85, 0.60, 3, 2, 16);   // half above 85 % GPU-bound, full after 3 calm seconds
    private static Ladder ladder = new Ladder(RULES, 0);
    static volatile float scale = 1f;
    static long halfSeconds;
    private static final Window second = new Window(1000);

    static void init() {
        guard.arm();
        ladder = new Ladder(RULES, 0);
        scale = 1f;
    }

    // TODO: Variant rounds (V-032)
    /** drawFxLayered entry (game thread): one decision a second while weather effects draw. */
    @Guarded(value = "guard", check = true)
    public static void tick() {
        if (second.due(System.currentTimeMillis()) < 0) return;
        FrameWindow.Stats s = FrameWindow.last(60);
        decide(GpuTimer.lastGpuMs, s.frames() == 0 ? -1 : s.p50Ms());
    }

    static void decide(double gpuMs, double frameMs) {
        if (gpuMs < 0 || frameMs <= 0) return;
        scale = ladder.step(gpuMs / frameMs) == 0 ? 1f : 0.5f;
        if (scale < 1f) halfSeconds++;
    }

    /** checkFbos: the buffer size for a screen size: the same at full scale, else rounded up to even. */
    public static int size(int screen) {
        float s = guard.on ? scale : 1f;
        return s >= 1f ? screen : ((int) Math.ceil(screen * s) + 1) & ~1;
    }

    /** drawFxLayered's composite: the texture's width or height as a full-size buffer would have it. */
    public static int hw(int hw) {
        float s = guard.on ? scale : 1f;
        return s >= 1f ? hw : Math.round(hw / s);
    }

    /** drawFxLayered's mask copy: Texture.rendershader2 with its source rectangle (texture pixels) at the scale. */
    public static void blit(zombie.core.textures.Texture t, float x, float y, float w, float h, int sx, int sy, int sw, int sh,
                            float r, float g, float b, float a) {
        float s = guard.on ? scale : 1f;
        if (s < 1f) { sx = Math.round(sx * s); sy = Math.round(sy * s); sw = Math.round(sw * s); sh = Math.round(sh * s); }
        t.rendershader2(x, y, w, h, sx, sy, sw, sh, r, g, b, a);
    }

    private static final int[] vp = new int[4];

    /** Weather passes name their player; TextureCombiner starts every character and item picture through the same method with -1. */
    static boolean scales(int player) { return player >= 0 && scale < 1f; }

    // TODO: Variant rounds (V-032)
    /** Render thread, after Core.DoStartFrameStuffSmartTextureFx: viewport and scissor at the scale (the projection stays). */
    @Guarded(value = "guard", check = true)
    public static void viewport(int player) {
        Threads.assertRender("weatherFxAuto viewport");
        if (!scales(player)) return;
        float s = scale;
        org.lwjgl.opengl.GL11.glGetIntegerv(org.lwjgl.opengl.GL11.GL_VIEWPORT, vp);
        org.lwjgl.opengl.GL11.glViewport(Math.round(vp[0] * s), Math.round(vp[1] * s), Math.round(vp[2] * s), Math.round(vp[3] * s));
        org.lwjgl.opengl.GL11.glGetIntegerv(org.lwjgl.opengl.GL11.GL_SCISSOR_BOX, vp);
        org.lwjgl.opengl.GL11.glScissor(Math.round(vp[0] * s), Math.round(vp[1] * s), Math.round(vp[2] * s), Math.round(vp[3] * s));
    }

    static String status() { return "weatherFxAuto: half " + halfSeconds + " s"; }

    // ---- the rewrite of WeatherFxMask (Rewrites row "weatherFxAuto") ----

    private static final String CORE = "zombie/core/Core", TEX = "zombie/core/textures/Texture";
    private static final ClassDesc ME = ClassDesc.of("pzbutter.WeatherFxScale");

    /** checkFbos: screen size reads through size(); drawFxLayered: getWidthHW/getHeightHW through hw(), rendershader2 through blit(). */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/iso/weather/fx/WeatherFxMask")) return pzbutter.Miss.because("WeatherFxScale.rewrite: !m.thisClass().asInternalName().equals(\"zombie/iso/weather/fx/WeatherFxMask\")");
        MethodTypeDesc intToInt = MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int);
        ClassDesc tex = ClassDesc.ofInternalName(TEX);
        CodeTransform fbos = (cb, e) -> {
            cb.with(e);
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(CORE)
                    && (i.name().equalsString("getScreenWidth") || i.name().equalsString("getScreenHeight")) && i.type().equalsString("()I"))
                cb.invokestatic(ME, "size", intToInt);
        };
        CodeTransform layered = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(TEX)) {
                if ((i.name().equalsString("getWidthHW") || i.name().equalsString("getHeightHW")) && i.type().equalsString("()I")) {
                    cb.with(e);
                    cb.invokestatic(ME, "hw", intToInt);
                    return;
                }
                if (i.name().equalsString("rendershader2") && i.type().equalsString("(FFFFIIIIFFFF)V")) {
                    var f = ConstantDescs.CD_float; var n = ConstantDescs.CD_int;
                    cb.invokestatic(ME, "blit", MethodTypeDesc.of(ConstantDescs.CD_void, tex, f, f, f, f, n, n, n, n, f, f, f, f));
                    return;
                }
            }
            cb.with(e);
        };
        var cf = FastTransform.classFile(loader);   // two passes: a chained pair of method-body transforms dropped the first
        byte[] one = cf.transformClass(m, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("checkFbos"), fbos));
        return cf.transformClass(cf.parse(one), ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("drawFxLayered"), layered));
    }
}
