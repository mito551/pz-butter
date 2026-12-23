package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.util.ArrayList;
import zombie.core.textures.ColorInfo;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.Texture;
import zombie.iso.IsoChunk;
import zombie.iso.IsoFloorBloodSplat;
import zombie.iso.IsoDirections;
import zombie.iso.IsoUtils;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;
import zombie.iso.sprite.IsoSprite;
import zombie.tileDepth.TileDepthModifier;

/** Blood on the floor. Every new splat orders the whole chunk (up to 1000 splats) redrawn, and every splat re-enables the same
 *  shader, so each one gets its own video-card call.
 *  1) splats in a row draw without the re-enable - one call per texture; 2) a blood-only chunk redraw runs at most once in GAP per
 *  chunk, and the last splat always arrives. */
public final class Blood {
    private Blood() {}

    static final long GAP = 100_000_000L;

    private static final class C { IsoChunk c; int z, frame; long t; boolean wait; }

    private static final ArrayList<C> l = new ArrayList<>();
    public static int waiting, now, held, drawn, joined;
    private static GenericSpriteRenderState st; private static int num, frame;

    public static void init() { pzbutter.WorldExit.join("hordeBlood", Blood::clear); }

    static void clear() { l.clear(); waiting = 0; st = null; }

    /** The invalidateRenderChunkLevel call inside IsoChunk.addBloodSplat. */
    public static void dirty(IsoChunk c, int z, long f) {
        if (!pzbutter.Settings.flag("hordeBlood")) { c.invalidateRenderChunkLevel(z, f); return; }
        try {
            long t = System.nanoTime(); C p = null;
            for (int i = 0; i < l.size(); i++) { C q = l.get(i); if (q.c == c && q.z == z) { p = q; break; } }
            if (p == null) {
                if (l.size() > 48) l.removeIf(q -> !q.wait && t - q.t > GAP);
                p = new C(); p.c = c; p.z = z; l.add(p);
            } else if (t - p.t < GAP) {
                held++;
                if (!p.wait) { p.wait = true; p.frame = HordeCore.frame; waiting++; }
                return;
            }
            if (p.wait) { p.wait = false; waiting--; }
            p.t = t; now++;
        } catch (Throwable t) { clear(); Events.guard.fail(t); }
        c.invalidateRenderChunkLevel(z, f);
    }

    /** Every OnTick. */
    static void flush(boolean all) {
        long t = System.nanoTime();
        for (int i = 0; i < l.size(); i++) {
            C p = l.get(i);
            if (!p.wait || !all && t - p.t < GAP) continue;
            p.wait = false; waiting--; p.t = t; now++;
            int k = HordeCore.frame - p.frame;
            java.util.List<IsoFloorBloodSplat> f = p.c.floorBloodSplatsFade;
            if (k > 0) for (int n = 0; n < f.size(); n++) {
                IsoFloorBloodSplat b = f.get(n);
                if (b.fade > 0) b.fade = Math.max(1, b.fade - k);   // they fade at the old pace
            }
            p.c.invalidateRenderChunkLevel(p.z, 1L);
        }
    }

    /** The renderBloodSplat call inside FBORenderCell.renderOneLevel_Blood. */
    public static void splat(IsoSprite s, float x, float y, float z, ColorInfo i) {
        if (!pzbutter.Settings.flag("hordeBlood")) { s.renderBloodSplat(x, y, z, i); return; }
        GenericSpriteRenderState g = zombie.core.SpriteRenderer.instance.states.getPopulatingActiveState(); drawn++;
        FBORenderChunkManager m = FBORenderChunkManager.instance; Texture t;
        if (g == st && g.numSprites == num && frame == HordeCore.frame && m.isCaching() && (t = s.getTextureForCurrentFrame(IsoDirections.N)) != null) {
            joined++;
            x -= m.renderChunk.chunk.wx * 8; y -= m.renderChunk.chunk.wy * 8;
            float sx = (int) IsoUtils.XToScreen(x, y, z, 0), sy = (int) IsoUtils.YToScreen(x, y, z, 0);
            sx -= t.getWidth() / 2.0F * 2.0F; sy -= t.getHeight() / 2.0F * 2.0F;
            sx += m.getXOffset(); sy += m.getYOffset();
            t.render(sx, sy, t.getWidth(), t.getHeight(), i.r, i.g, i.b, i.a, TileDepthModifier.instance);
        } else s.renderBloodSplat(x, y, z, i);
        st = g; num = g.numSprites; frame = HordeCore.frame;
    }
}
