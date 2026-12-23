package pzbutter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.lwjgl.opengl.GL11;

/**
 * devGlAttribProbe (audit R-05, C-416, measurement only): performRenderCharacter saves and restores all GL state around a character.
 * Every 512th character the state is read before the push and again before the pop; each name that differs is logged once. That list is
 * what a smaller restore would have to cover. The reads stall the driver, so no timing run uses this. Render thread only.
 */
@On(Threads.Kind.ANY)
public final class GlAttribProbe {
    private GlAttribProbe() {}

    public static final Guard guard = new Guard("devGlAttribProbe");

    private static final String[] NAMES = {"blend", "depthTest", "stencilTest", "scissorTest", "cullFace", "alphaTest", "texture2d",
        "lighting", "polygonOffset", "colorMaterial", "normalize", "vertexArray", "normalArray", "colorArray", "texCoordArray",
        "blendSrcRgb", "blendDstRgb", "blendSrcAlpha", "blendDstAlpha", "depthFunc", "depthMask", "cullMode", "alphaFunc", "stencilFunc",
        "stencilRef", "stencilMask", "matrixMode", "activeTexture", "program", "arrayBuffer", "elementBuffer", "vertexArrayObject",
        "framebuffer", "viewport", "colorMask", "texture0", "texture1", "texture2", "texture3", "attribs"};
    private static final int[] ENABLES = {3042, 2929, 2960, 3089, 2884, 3008, 3553, 2896, 32823, 2903, 2977, 32884, 32885, 32886, 32888};
    private static final int[] INTS = {32969, 32968, 32971, 32970, 2932, 2930, 2885, 3009, 2962, 2967, 2968, 2976, 34016, 35725,
        34964, 34965, 34229, 36006};

    private static final HashSet<String> seen = new HashSet<>();
    private static long characters, sampled;
    private static int[] before;

    static void init() { guard.on = Settings.enabled && Settings.flag("devGlAttribProbe"); }

    /** performRenderCharacter's glPushAttrib. */
    public static void pushAttrib(int mask) {
        if (guard.on) try {
            before = characters++ % 512 == 0 ? snapshot() : null;
        } catch (Throwable t) { before = null; guard.fail(t); }
        GL11.glPushAttrib(mask);
    }

    /** performRenderCharacter's glPopAttrib. */
    public static void popAttrib() {
        if (guard.on && before != null) try {
            for (String line : changed(NAMES, before, snapshot(), seen)) Log.say("devGlAttribProbe: changed inside a character: " + line);
            // says the probe runs even when nothing differs: silence alone cannot be told from a hook that never fired
            if (sampled++ % 20 == 0) Log.say("devGlAttribProbe: " + sampled + " characters compared, " + seen.size() + " states seen changing");
            before = null;
        } catch (Throwable t) { before = null; guard.fail(t); }
        GlPops.popAttrib();   // the real pop, plus what GlPops would have added at this call site
    }

    static List<String> changed(String[] names, int[] a, int[] b, HashSet<String> seen) {
        var out = new ArrayList<String>();
        for (int i = 0; i < names.length; i++)
            if (a[i] != b[i] && seen.add(names[i])) out.add(names[i] + " " + a[i] + " -> " + b[i]);
        return out;
    }

    private static int[] snapshot() {
        int[] s = new int[NAMES.length];
        int i = 0;
        for (int cap : ENABLES) s[i++] = GL11.glIsEnabled(cap) ? 1 : 0;
        for (int name : INTS) s[i++] = GL11.glGetInteger(name);
        int[] four = new int[16];
        GL11.glGetIntegerv(2978, four);   // viewport
        s[i++] = java.util.Arrays.hashCode(four);
        GL11.glGetIntegerv(3107, four);   // color write mask
        s[i++] = java.util.Arrays.hashCode(four);
        int unit = GL11.glGetInteger(34016);
        for (int u = 0; u < 4; u++) {
            org.lwjgl.opengl.GL13.glActiveTexture(33984 + u);
            s[i++] = GL11.glGetInteger(32873);
        }
        org.lwjgl.opengl.GL13.glActiveTexture(unit);
        int attribs = 0;
        for (int a = 0; a < 16; a++)
            if (org.lwjgl.opengl.GL20.glGetVertexAttribi(a, 34338) != 0) attribs |= 1 << a;
        s[i] = attribs;
        return s;
    }
}
