package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import zombie.GameTime;
import zombie.core.Color;
import zombie.core.textures.ColorInfo;
import zombie.core.PerformanceSettings;
import zombie.core.ShaderHelper;
import zombie.core.opengl.RenderThread;
import zombie.core.sprite.GenericSpriteRenderState;import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.debug.DebugOptions;
import zombie.iso.IsoCamera;
import zombie.iso.IsoFloorBloodSplat;
import zombie.iso.IsoChunk;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoUtils;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;
import zombie.iso.fboRenderChunk.FBORenderCutaways;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteManager;
import zombie.iso.weather.fx.WeatherFxMask;
import zombie.tileDepth.TileDepthModifier;

/** Blood on the floor in one batch. The game gives every splat its own sprite with all the checks at each chunk redraw (6500
 *  splats per frame in a fight). The redraw's first splat the game draws - it sets the shader, blending and depth; every next one
 *  in a row is written into one array and drawn in the same state, the same order, the same numbers. */
public final class Pack extends TextureDraw.GenericDrawer {
    private static final int MAX = 8192, W = 36;   // splats in a batch, numbers per splat
    private static final ConcurrentLinkedQueue<Pack> pool = new ConcurrentLinkedQueue<>();
    private static volatile boolean broken;
    private int[] v = new int[W * 512]; private int n; private Texture[] tx = new Texture[64]; private int[] from = new int[64]; private int runs; private Texture depth;
    // ---------- game thread ----------
    private static Pack cur; private static GenericSpriteRenderState st; private static int num, frame;
    static int packs, packed;   // num - how many sprites there were right after our batch
    private static final ArrayList<ArrayList<IsoFloorBloodSplat>> by = new ArrayList<>();
    private static final boolean[] used = new boolean[IsoFloorBloodSplat.FLOOR_BLOOD_TYPES.length];
    private static final String[] NAME = IsoFloorBloodSplat.FLOOR_BLOOD_TYPES;
    private static final float[] mr = new float[64], mg = new float[64], mb = new float[64]; private static final byte[] sq = new byte[64];   // the square's light: 0 not computed, 1 draw, 2 not drawn, 3 a black room
    private static final ColorInfo inf = new ColorInfo(); private static final TextureDraw tpl = new TextureDraw();

    static {
        for (int i = 0; i < NAME.length; i++) by.add(new ArrayList<>());
    }

    public static void init() { pzbutter.WorldExit.join("hordePack", () -> { cur = null; st = null; for (var l : by) l.clear(); }); }

    /** x%1000 for floats without the slow division-with-remainder instruction; the result is the same to the bit. */
    static float mod(float x) {
        if (!(x > -1e12f && x < 1e12f)) return x % 1000f;
        double d = x, r = d - (double) (long) (d / 1000.0) * 1000.0;
        if (d >= 0) { if (r < 0) r += 1000; } else if (r > 0) r -= 1000;
        return (float) r;
    }

    /** FBORenderCell.renderOneLevel_Blood(chunk, floor, bounds): true - we drew it. */
    public static boolean chunk(FBORenderCell cell, IsoChunk c, int z, int x0, int y0, int x1, int y1) {
        if (broken || !Sched.packOn
            || !DebugOptions.instance.terrain.renderTiles.bloodDecals.getValue()) return false;
        FBORenderChunkManager m = FBORenderChunkManager.instance;
        if (!m.isCaching() || WeatherFxMask.isRenderingMask()) return false;
        int opt = zombie.core.Core.getInstance().getOptionBloodDecals(); if (opt == 0) return true;
        ArrayList<IsoFloorBloodSplat> fade = c.floorBloodSplatsFade; var all = c.floorBloodSplats;
        if (fade.isEmpty() && all.isEmpty()) return true;
        try {
            int cx = c.wx * 8, cy = c.wy * 8, left = 0;
            var idx = IsoChunk.renderByIndex[opt - 1];
            for (int i = 0; i < fade.size(); i++) {
                IsoFloorBloodSplat b = fade.get(i);
                if ((b.index < 1 || b.index > 10 || idx[b.index - 1] != 0) && !(cx + b.x < x0) && !(cx + b.x > x1) && !(cy + b.y < y0) && !(cy + b.y > y1)
                    && (int) Math.floor(b.z) == z && b.type >= 0 && b.type < NAME.length) { b.chunk = c; by.get(b.type).add(b); used[b.type] = true; left++; }
            }
            for (int i = 0, k = all.size(); i < k; i++) {
                IsoFloorBloodSplat b = all.get(i);
                if ((b.index < 1 || b.index > 10 || idx[b.index - 1] != 0) && !(cx + b.x < x0) && !(cx + b.x > x1) && !(cy + b.y < y0) && !(cy + b.y > y1)
                    && (int) Math.floor(b.z) == z && b.type >= 0 && b.type < NAME.length) { b.chunk = c; by.get(b.type).add(b); used[b.type] = true; left++; }
            }
            if (left == 0) return true;
            Arrays.fill(sq, (byte) 0);
            int pi = IsoCamera.frameState.playerIndex;
            FBORenderCutaways.ChunkLevelData cut = c.getCutawayDataForLevel(z);
            float age = (float) GameTime.getInstance().getWorldAgeHours();
            for (int t = 0; t < NAME.length; t++)
                if (used[t]) {
                    used[t] = false; ArrayList<IsoFloorBloodSplat> l = by.get(t);
                    IsoSprite s = IsoFloorBloodSplat.spriteMap.get(NAME[t]);
                    if (s == null) {
                        s = IsoSprite.CreateSprite(IsoSpriteManager.instance);
                        s.LoadSingleTexture(NAME[t]);
                        IsoFloorBloodSplat.spriteMap.put(NAME[t], s);
                    }
                    type(cell, c, z, pi, cut, age, l, s, m);
                    l.clear();
                }
        } catch (Throwable t) {
            for (var l : by) l.clear();
            Arrays.fill(used, false); cur = null; broken = true;
            Events.guard.fail(t);
        }
        return true;
    }

    private static void type(FBORenderCell cell, IsoChunk c, int z, int pi, FBORenderCutaways.ChunkLevelData cut, float age, ArrayList<IsoFloorBloodSplat> l, IsoSprite s, FBORenderChunkManager m) {
        Texture t = s.getTextureForCurrentFrame(IsoDirections.N);
        GenericSpriteRenderState g = zombie.core.SpriteRenderer.instance.states.getPopulatingActiveState();
        int bx = c.wx * 8, byy = c.wy * 8, ox = m.renderChunk.chunk.wx * 8, oy = m.renderChunk.chunk.wy * 8; boolean tp = false;
        float tw = 0, th = 0, hw = 0, hh = 0, gx = 0, gy = 0, tx0 = 0, ty0 = 0;
        if (t != null) { tw = t.getWidth(); th = t.getHeight(); hw = t.getWidth() / 2.0F * 2.0F; hh = t.getHeight() / 2.0F * 2.0F; gx = m.getXOffset(); gy = m.getYOffset(); tx0 = t.offsetX; ty0 = t.offsetY; }
        for (int i = 0, k = l.size(); i < k; i++) {
            IsoFloorBloodSplat b = l.get(i);
            float aa = (b.x + b.y / b.x) * (b.type + 1), bb = aa * b.x / b.y * (b.type + 1) / (aa + b.y), cc = bb * aa * bb * b.x / (b.y + 2.0F);
            aa *= 42367.543F; bb *= 6367.123F; cc *= 23367.133F;
            aa = mod(aa) / 1000.0F; bb = mod(bb) / 1000.0F; cc = mod(cc) / 1000.0F; if (aa > 0.25F) aa = 0.25F;
            float r = 1.0F - aa * 2.0F, gr = r, bl = r, a = 0.27F; r += bb / 3.0F; gr -= cc / 3.0F; bl -= cc / 3.0F;
            float d = age - b.worldAge;
            if (d >= 0.0F && d < 72.0F) { float f = 1.0F - d / 72.0F, q = 0.2F + f * 0.8F; r *= q; gr *= q; bl *= q; a *= 0.25F + f * 0.75F; }
            else { r *= 0.2F; gr *= 0.2F; bl *= 0.2F; a *= 0.25F; }
            if (b.fade > 0) { a = a * (b.fade / (PerformanceSettings.getLockFPS() * 5.0F)); if (--b.fade == 0) b.chunk.floorBloodSplatsFade.remove(b); }
            int lx = (int) Math.floor(b.x), ly = (int) Math.floor(b.y);
            if (lx < 0 || ly < 0 || lx > 7 || ly > 7) continue;
            int at = lx + ly * 8, f = sq[at];   // outside the chunk there is no square - the game skips such a splat too
            if (f == 0) {
                IsoGridSquare q = c.getGridSquare(lx, ly, z);
                if (!cut.shouldRenderSquare(pi, q)) f = 2;
                else {
                    f = cell.isBlackedOutBuildingSquare(q) ? 3 : 1;
                    int l0 = q.getVertLight(0, pi), l1 = q.getVertLight(1, pi), l2 = q.getVertLight(2, pi), l3 = q.getVertLight(3, pi);
                    mr[at] = (Color.getRedChannelFromABGR(l0) + Color.getRedChannelFromABGR(l1) + Color.getRedChannelFromABGR(l2) + Color.getRedChannelFromABGR(l3)) / 4.0F;
                    mg[at] = (Color.getGreenChannelFromABGR(l0) + Color.getGreenChannelFromABGR(l1) + Color.getGreenChannelFromABGR(l2) + Color.getGreenChannelFromABGR(l3)) / 4.0F;
                    mb[at] = (Color.getBlueChannelFromABGR(l0) + Color.getBlueChannelFromABGR(l1) + Color.getBlueChannelFromABGR(l2) + Color.getBlueChannelFromABGR(l3)) / 4.0F;
                }
                sq[at] = (byte) f;
            }
            if (f == 2 || t == null) continue;
            if (f == 3) r = gr = bl = 0;
            r *= mr[at]; gr *= mg[at]; bl *= mb[at];
            Blood.drawn++;
            float px = bx + b.x, py = byy + b.y; Pack p = cur;
            if (p == null || g != st || g.numSprites != num || frame != HordeCore.frame || p.n >= MAX) {
                // the first splat the game draws; the batch stands right behind it
                inf.r = r; inf.g = gr; inf.b = bl; inf.a = a;
                s.renderBloodSplat(px, py, b.z, inf);
                p = pool.poll(); if (p == null) p = new Pack(); cur = p;
                zombie.core.SpriteRenderer.instance.drawGeneric(p);
                st = g; num = g.numSprites; frame = HordeCore.frame; packs++;
                continue;
            }
            if (!tp) { tp = true; tpl.reset(); TextureDraw.Create(tpl, t, 0f, 0f, tw, th, 1f, 1f, 1f, 1f, TileDepthModifier.instance); cacheTplUv(); }
            if (p.runs == 0 || p.tx[p.runs - 1] != t) {
                if (p.runs == 0) p.depth = tpl.tex1;
                else if (p.depth != tpl.tex1) { cur = null; i--; Blood.drawn--; if (b.fade > 0) b.fade++; continue; }
                if (p.runs == p.tx.length) { p.tx = Arrays.copyOf(p.tx, p.runs * 2); p.from = Arrays.copyOf(p.from, p.runs * 2); }
                p.tx[p.runs] = t; p.from[p.runs++] = p.n;
            }
            px -= ox; py -= oy;
            float sx = (int) IsoUtils.XToScreen(px, py, b.z, 0), sy = (int) IsoUtils.YToScreen(px, py, b.z, 0);
            sx -= hw; sy -= hh; sx += gx; sy += gy; sx += tx0; sy += ty0;
            p.add(sx, sy, sx + tw, sy + th, Color.colorToABGR(r, gr, bl, a));
            Blood.joined++; packed++;
        }
    }

    private static final int[] tplUv = new int[16];

    private static void cacheTplUv() {
        TextureDraw t = tpl;
        boolean d = t.tex1 != null;
        tplUv[0] = Float.floatToRawIntBits(t.u0); tplUv[1] = Float.floatToRawIntBits(t.v0);
        tplUv[2] = d ? Float.floatToRawIntBits(t.tex1U0) : 0; tplUv[3] = d ? Float.floatToRawIntBits(t.tex1V0) : 0;
        tplUv[4] = Float.floatToRawIntBits(t.u1); tplUv[5] = Float.floatToRawIntBits(t.v1);
        tplUv[6] = d ? Float.floatToRawIntBits(t.tex1U1) : 0; tplUv[7] = d ? Float.floatToRawIntBits(t.tex1V1) : 0;
        tplUv[8] = Float.floatToRawIntBits(t.u2); tplUv[9] = Float.floatToRawIntBits(t.v2);
        tplUv[10] = d ? Float.floatToRawIntBits(t.tex1U2) : 0; tplUv[11] = d ? Float.floatToRawIntBits(t.tex1V2) : 0;
        tplUv[12] = Float.floatToRawIntBits(t.u3); tplUv[13] = Float.floatToRawIntBits(t.v3);
        tplUv[14] = d ? Float.floatToRawIntBits(t.tex1U3) : 0; tplUv[15] = d ? Float.floatToRawIntBits(t.tex1V3) : 0;
    }

    private void add(float x0, float y0, float x1, float y1, int col) {
        int i = n++ * W; if (i + W > v.length) v = Arrays.copyOf(v, v.length * 2);
        int[] vv = this.v, u = tplUv;
        int X0 = Float.floatToRawIntBits(x0), Y0 = Float.floatToRawIntBits(y0), X1 = Float.floatToRawIntBits(x1), Y1 = Float.floatToRawIntBits(y1);
        vv[i] = X0; vv[i + 1] = Y0; vv[i + 2] = u[0]; vv[i + 3] = u[1]; vv[i + 4] = col;
        vv[i + 5] = u[2]; vv[i + 6] = u[3]; vv[i + 7] = vv[i + 8] = 0;
        vv[i + 9] = X1; vv[i + 10] = Y0; vv[i + 11] = u[4]; vv[i + 12] = u[5]; vv[i + 13] = col;
        vv[i + 14] = u[6]; vv[i + 15] = u[7]; vv[i + 16] = vv[i + 17] = 0;
        vv[i + 18] = X1; vv[i + 19] = Y1; vv[i + 20] = u[8]; vv[i + 21] = u[9]; vv[i + 22] = col;
        vv[i + 23] = u[10]; vv[i + 24] = u[11]; vv[i + 25] = vv[i + 26] = 0;
        vv[i + 27] = X0; vv[i + 28] = Y1; vv[i + 29] = u[12]; vv[i + 30] = u[13]; vv[i + 31] = col;
        vv[i + 32] = u[14]; vv[i + 33] = u[15]; vv[i + 34] = vv[i + 35] = 0;
    }

    // ---------- render thread: the shader, the matrices and the blending stayed from the first splat ----------
    private static int vbo, ibo; private static ByteBuffer buf; private static java.nio.IntBuffer ibuf; static volatile int draws;

    @Override public void render() {
        if (n == 0 || broken) return;
        zombie.core.SpriteRenderer.RingBuffer rb = zombie.core.SpriteRenderer.ringBuffer;
        try {
            if (vbo == 0) create();
            int bytes = n * W * 4;
            if (buf == null || buf.capacity() < bytes) {
                buf = BufferUtils.createByteBuffer(Math.max(1 << 18, bytes * 2));
                ibuf = buf.asIntBuffer();
            }
            buf.clear(); ibuf.clear(); ibuf.put(v, 0, n * W); buf.limit(bytes);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo); GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buf, GL15.GL_STREAM_DRAW);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ibo);
            GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 36, 0L);
            GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, 36, 8L);
            GL20.glVertexAttribPointer(2, 4, GL11.GL_UNSIGNED_BYTE, true, 36, 16L);
            GL20.glVertexAttribPointer(3, 2, GL11.GL_FLOAT, false, 36, 20L);
            GL20.glVertexAttribPointer(4, 2, GL11.GL_FLOAT, false, 36, 28L);
            if (rb.lastRenderedTexture1 != depth) {
                GL13.glActiveTexture(GL13.GL_TEXTURE1);
                if (depth != null) GL11.glBindTexture(GL11.GL_TEXTURE_2D, depth.getID());
                else GL11.glDisable(GL11.GL_TEXTURE_2D);
                GL13.glActiveTexture(GL13.GL_TEXTURE0); rb.lastRenderedTexture1 = depth;
            }
            ShaderHelper.setModelViewProjection();
            for (int i = 0; i < runs; ) {
                Texture t = tx[i]; int id = t.getID(), a = from[i], e = i + 1;
                while (e < runs && tx[e].getID() == id) e++;
                int b = e < runs ? from[e] : n;
                t.bind(); rb.lastRenderedTexture0 = t;
                GL12.glDrawRangeElements(GL11.GL_TRIANGLES, a * 4, b * 4 - 1, (b - a) * 6, GL11.GL_UNSIGNED_SHORT, a * 12L);
                draws++; i = e;
            }
        } catch (Throwable t) { broken = true; Events.guard.fail(t); }
        finally { rb.restoreVbos = true; }
    }

    private static void create() {
        ShortBuffer s = BufferUtils.createShortBuffer((MAX + 1) * 6);
        for (int i = 0; i <= MAX; i++) {
            int k = i * 4;
            s.put((short) k).put((short) (k + 1)).put((short) (k + 2)).put((short) k).put((short) (k + 2)).put((short) (k + 3));
        }
        s.flip();
        ibo = GL15.glGenBuffers(); GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ibo); GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, s, GL15.GL_STATIC_DRAW);
        vbo = GL15.glGenBuffers();
    }

    @Override public void postRender() {
        for (int i = 0; i < runs; i++) tx[i] = null;
        n = runs = 0; depth = null; pool.add(this);
    }
}
