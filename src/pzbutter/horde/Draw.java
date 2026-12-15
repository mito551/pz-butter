package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import zombie.characters.IsoZombie;
import zombie.core.opengl.GLStateRenderThread;
import zombie.core.skinnedmodel.model.ModelInstanceRenderData;
import zombie.core.skinnedmodel.model.ModelSlotRenderData;
import zombie.core.skinnedmodel.model.VertexBufferObject;
import zombie.core.skinnedmodel.shader.Shader;
import zombie.core.textures.Texture;

/** The render thread: zombies as real models. The same look, but without saving the whole GL state per zombie, and light and palette once per shader instead of per clothing item. */
public final class Draw {
    private Draw() {}

    static final pzbutter.Guard guard = Bones.guard;

    public static long drawn, parts, palettes;

    /** performRenderCharacter; false lets the game's own body answer. */
    public static Boolean character(Object o) {
        ModelSlotRenderData d = (ModelSlotRenderData) o;
        if (!Sched.animOn || zombie.core.Core.debug || !(d.character instanceof IsoZombie) || d.debugChunkState || !safe(d)) return Boolean.FALSE;
        try { draw(d); } catch (Throwable t) { guard.fail(t); }
        finally { restore(); }
        return Boolean.TRUE;
    }

    private static boolean safe(ModelSlotRenderData d) {
        try { return can(d); } catch (Throwable t) { guard.fail(t); return false; }
    }

    private static boolean can(ModelSlotRenderData d) {
        zombie.debug.DebugOptions g = zombie.debug.DebugOptions.instance;
        if (g.fboRenderChunk.nolighting.getValue() || g.isoSprite.characterMipmapColors.getValue()
            || g.character.debug.render.skipCharacters.getValue() || g.debugDrawSkipDrawNonSkinnedModel.getValue()) return false;
        var l = d.ready ? d.modelData : d.readyModelData;
        for (int i = 0, n = l.size(); i < n; i++) {
            Shader e = l.get(i).model.effect;
            if (e == null || e.isInstanced() || e.getID() == 0) return false;
        }
        return true;
    }

    private static void draw(ModelSlotRenderData d) {
        GL11.glEnable(3042); GL11.glBlendFunc(770, 771); GL11.glEnable(3008); GL11.glAlphaFunc(516, 0.01F); GL11.glEnable(2929); GL11.glDisable(3089);
        GLStateRenderThread.DepthMask.restore();
        var l = d.ready ? d.modelData : d.readyModelData;
        zombie.core.skinnedmodel.model.Model.CharacterModelCameraBegin(d); GL11.glDepthFunc(513);
        try {
            float dv = VertexBufferObject.getDepthValueAt(0, 0, 0), td = d.squareDepth - (dv + 1.0F) / 2.0F + 0.5F - 1.0E-4F;
            d.modelSlot.model.targetDepth = td;
            if (d.alpha < 0.01F || d.animPlayer == null) return;
            drawn++;
            Shader cur = null; int cull = -2, pal = -1, light = -1; Object player = null; boolean second = false;
            for (int i = 0, n = l.size(); i < n; i++) {
                ModelInstanceRenderData p = l.get(i);
                var m = p.modelInstance; m.targetDepth = td; p.tintR = m.tintR; p.tintG = m.tintG; p.tintB = m.tintB; p.tex = m.tex;
                Texture tex = p.tex != null ? p.tex : m.model.tex;
                if (tex == null) continue;
                if (i > 0 && !second) { second = true; GLStateRenderThread.Blend.restore(); GLStateRenderThread.DepthMask.restore(); GLStateRenderThread.ScissorTest.restore(); }   // as in the game: from the second part - its own current state
                int c = m.modelScript == null || m.modelScript.cullFace == -1 ? 1028 : m.modelScript.cullFace;
                if (c != cull) { if (c == 0) GL11.glDisable(2884); else { if (cull <= 0) GL11.glEnable(2884); GL11.glCullFace(c); } cull = c; }
                Shader e = p.model.effect;
                if (e != cur) { e.Start(); cur = e; pal = -1; light = -1; }
                if (e.isStatic) e.setTransformMatrix(p.xfrm, true);
                else {
                    Clips.Skin k = p.matrixPaletteValid ? Clips.known(m.model.tag) : null;
                    int id = k != null && k.ok ? k.id : -1;
                    if (id < 0 || id != pal || player != m.animPlayer) { e.setMatrixPalette(p.matrixPalette); palettes++; pal = id; player = m.animPlayer; }
                }
                int lt = p.ignoreLighting ? 1 : 0;
                if (light < 0) { e.setLights(d, 5); e.setLightingAmount(1.0F); e.setAlpha(d.alpha); e.setScale(d.finalScale); }
                if (light != lt) { light = lt; if (lt == 1) e.setAmbient(1, 1, 1); else e.setAmbient(d.ambientR * 0.45F, d.ambientG * 0.45F, d.ambientB * 0.45F); }
                e.setTexture(p.tex != null ? p.tex : p.model.tex, "Texture", 0);
                e.setTargetDepth(m.parent != null ? m.parent.targetDepth : m.targetDepth);
                e.setDepthBias(p.depthBias / 50.0F); e.setHueShift(p.hue); e.setTint(p.tintR, p.tintG, p.tintB);
                p.model.mesh.Draw(e); parts++;
                if (d.finalScale != 1) { e.setScale(1.0F); light = -1; }
            }
            if (cur != null) cur.End();
        } finally { zombie.core.skinnedmodel.model.Model.CharacterModelCameraEnd(); }
    }

    /** What the game's glPopAttrib did: our changes back, the rest with its own state accounting. */
    private static void restore() {
        GL11.glDisable(2884); GL11.glCullFace(1029);
        for (int i = 0; i < 5; i++) GL20.glEnableVertexAttribArray(i);
        GL20.glDisableVertexAttribArray(5); GL13.glActiveTexture(33984);
        Texture.lastTextureID = -1; GL11.glEnable(3553); zombie.core.SpriteRenderer.ringBuffer.restoreVbos = true;
        GL11.glDisable(2929); GL11.glEnable(3042); GL11.glEnable(3008); GL11.glAlphaFunc(516, 0.0F); GLStateRenderThread.restore();
    }
}
