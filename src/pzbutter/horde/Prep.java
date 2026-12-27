package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.nio.FloatBuffer;
import org.lwjgl.BufferUtils;
import zombie.core.Core;
import zombie.core.skinnedmodel.advancedanimation.AnimatedModel;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.Model;
import zombie.core.skinnedmodel.model.ModelInstance;
import zombie.core.skinnedmodel.model.ModelSlotRenderData;
import zombie.core.skinnedmodel.model.SkinningData;
import zombie.core.skinnedmodel.shader.Shader;

/** Model preparation for drawing: the matrix palette in one piece, without the shader properties only the debug instanced path needs. */
public final class Prep {
    private Prep() {}

    static final String RD = "zombie.core.skinnedmodel.advancedanimation.AnimatedModel$AnimatedModelInstanceRenderData";
    static final String SR = "zombie.core.skinnedmodel.model.ModelSlotRenderData";

    public static long fast, slow, made, ready;

    /** ModelSlotRenderData.initModel: the frame's first model prep runs the batch first. */
    public static void slot(Object o) { try { Bones.batch(); } catch (Throwable t) { Bones.guard.fail(t); } }

    /** initMatrixPalette; false lets the game's own body answer. */
    public static Boolean palette(Object o) {
        var d = (AnimatedModel.AnimatedModelInstanceRenderData) o;
        if (Sched.animOn) {
            try { if (quick(d)) { fast++; return Boolean.TRUE; } } catch (Throwable t) { Bones.guard.fail(t); }
            slow++;
        }
        return Boolean.FALSE;
    }

    static boolean quick(AnimatedModel.AnimatedModelInstanceRenderData d) {
        AnimationPlayer p = d.modelInstance.animPlayer;
        if (p == null || !p.isReady() || d.modelInstance.model.isStatic) return false;
        SkinningData to = (SkinningData) d.modelInstance.model.tag; if (to == null) return false;
        Bones.ensure(p); Bones.St s = Bones.get(p); if (s == null) return false;
        Clips.Skin k = Clips.skin(to, p.skinningData); if (!k.ok) return false;
        int n = k.n * 16; FloatBuffer q = d.matrixPalette;
        if (q == null || q.capacity() < n) q = d.matrixPalette = BufferUtils.createFloatBuffer(Math.max(960, n));
        synchronized (s) {
            if (!s.flat) return false;
            float[] b = pal(s, k); q.clear(); q.put(b, 0, n); q.flip();
        }
        d.animPlayerAngle = p.getRenderedAngle(); d.matrixPaletteValid = true;
        return true;
    }

    /** The skeleton k's palette from the ready ones; none - compute. Called under s's lock. */
    static float[] pal(Bones.St s, Clips.Skin k) {
        int j = -1, f = HordeCore.frame;
        for (int i = 0; i < 4; i++) if (s.pid[i] == k.id) { j = i; break; }
        boolean fresh = false;
        if (j < 0) {
            j = 0;
            for (int i = 1; i < 4; i++) if (s.pfr[i] < s.pfr[j]) j = i;
            s.pid[j] = k.id; s.ps[j] = k; s.pver[j] = s.ver - 1;
            fresh = true;
        }
        s.pfr[j] = f;
        if (s.pver[j] != s.ver || s.pal[j] == null || s.pal[j].length < k.n * 16) { fill(s, k, j, fresh); made++; }
        else ready++;
        return s.pal[j];
    }

    /** In the pool right after the bones: the palettes read in the last frames. */
    static void warm(Bones.St s) {
        synchronized (s) { warmLocked(s); }
    }

    static void warmLocked(Bones.St s) {
        if (!s.flat || s.pend) return;
        for (int j = 0; j < 4; j++) if (s.pid[j] != 0 && s.pver[j] != s.ver && HordeCore.frame - s.pfr[j] <= 30) fill(s, s.ps[j], j, false);
    }

    private static void fill(Bones.St s, Clips.Skin k, int j, boolean initIdentity) {
        int n = k.n; float[] b = s.pal[j];
        if (b == null || b.length < n * 16) {
            b = s.pal[j] = new float[n * 16];
            for (int i = 0; i < n; i++) { int a = i * 16; b[a] = b[a + 5] = b[a + 10] = b[a + 15] = 1; }
        } else if (initIdentity) {
            java.util.Arrays.fill(b, 0, n * 16, 0);
            for (int i = 0; i < n; i++) { int a = i * 16; b[a] = b[a + 5] = b[a + 10] = b[a + 15] = 1; }
        }
        float[] m = s.m, t = k.off; int[] map = k.map;
        for (int i = 0; i < map.length; i++) {
            int to1 = map[i]; if (to1 < 0) continue;
            int a = i * 12, c = to1 * 12, o = to1 * 16;
            float t0 = t[c], t1 = t[c + 1], t2 = t[c + 2], t3 = t[c + 3];
            float t4 = t[c + 4], t5 = t[c + 5], t6 = t[c + 6], t7 = t[c + 7];
            float t8 = t[c + 8], t9 = t[c + 9], ta = t[c + 10], tb = t[c + 11];
            float x = m[a], y = m[a + 1], z = m[a + 2];
            b[o] = x * t0 + y * t4 + z * t8; b[o + 1] = x * t1 + y * t5 + z * t9; b[o + 2] = x * t2 + y * t6 + z * ta; b[o + 3] = x * t3 + y * t7 + z * tb + m[a + 3];
            x = m[a + 4]; y = m[a + 5]; z = m[a + 6];
            b[o + 4] = x * t0 + y * t4 + z * t8; b[o + 5] = x * t1 + y * t5 + z * t9; b[o + 6] = x * t2 + y * t6 + z * ta; b[o + 7] = x * t3 + y * t7 + z * tb + m[a + 7];
            x = m[a + 8]; y = m[a + 9]; z = m[a + 10];
            b[o + 8] = x * t0 + y * t4 + z * t8; b[o + 9] = x * t1 + y * t5 + z * t9; b[o + 10] = x * t2 + y * t6 + z * ta; b[o + 11] = x * t3 + y * t7 + z * tb + m[a + 11];
        }
        s.pver[j] = s.ver;
    }

    private static boolean inst(Shader e) { return Core.debug || e == null || e.isInstanced(); }

    /** init; false lets the game's own body answer. */
    public static Boolean init(Object o) {
        var d = (AnimatedModel.AnimatedModelInstanceRenderData) o;
        boolean own = false;
        if (Sched.animOn) try { own = !inst(d.modelInstance.model.effect); } catch (Throwable t) { Bones.guard.fail(t); }
        if (!own) return Boolean.FALSE;
        if (d.matrixPaletteValid) d.matrixPalette.position(0);
        if (d.modelInstance.getTextureInitializer() != null) d.modelInstance.getTextureInitializer().renderMain();
        return Boolean.TRUE;
    }

    public static boolean noProps(Object o, Object pr, boolean b) { return Sched.animOn && !Core.debug; }

    public static boolean noLights(Object o, Object s, int n) { return Sched.animOn && !inst(((Model) o).effect); }
}
