package pzbutter;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Random;

/** Phase G: puddleCache against the game's own RenderData.addSquare. */
final class WeatherTest {
    private WeatherTest() {}

    static void run() {
        rebuildTriggers();
        expiryStaggered();
        chunkReuseDrops();
        invalidateMarksLevelPair();
        puddleCacheResetsOnWorldExit();
        cachedBytesEqualStockPack();
        patchAppliesLightsJiggleDepth();
        reuploadTriggers();
        clamp64();
        emptyFrameDropped();
        planStartsAreVirtual();
        jiggleFoldedMatrix();
        segFreezesBlock();
        depthSameAcrossChunk();
        movedSquaresRebuild();
        fogRectPacking();
        fogScaleClamp();
        fogFallbackLatched();
        fogRewrite();
        fogMaskMatchesStock();
        fogMaskRefreshes();
        fogMaskRewrite();
        fogInPlaceRules();
        rewrites();
    }

    static void rebuildTriggers() {
        assert !PuddleCache.rebuild(5, 5, 7L, 7L, false, 10, 20) : "nothing changed";
        assert PuddleCache.rebuild(6, 5, 7L, 7L, false, 10, 20) : "size";
        assert PuddleCache.rebuild(5, 5, 8L, 7L, false, 10, 20) : "cutaway mask";
        assert PuddleCache.rebuild(5, 5, 7L, 7L, true, 10, 20) : "bake";
        assert PuddleCache.rebuild(5, 5, 7L, 7L, false, 20, 20) && !PuddleCache.rebuild(5, 5, 7L, 7L, false, 19, 20) : "expiry frame";
    }

    static void expiryStaggered() {
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        for (int wx = 0; wx < 8; wx++) for (int wy = 0; wy < 8; wy++) {
            long e = PuddleCache.expiry(100, 60, wx, wy, 0);
            assert e >= 130 && e <= 160 : "between half and all of the interval: " + e;
            seen.add(e);
        }
        assert seen.size() > 10 : "spread over chunks, not one frame: " + seen.size();
        assert PuddleCache.expiry(5, 1, 3, 4, 0) == 6 : "interval 1: the next frame";
    }

    static void chunkReuseDrops() {
        PuddleCache.reset();
        Object lv = new Object(), other = new Object();
        PuddleCache.batch(lv, 0);
        PuddleCache.batch(lv, 1);
        PuddleCache.batch(other, 0);
        PuddleCache.chunkReused(lv);
        assert PuddleCache.batches() == 1 : "a recycled chunk's render levels lose every batch, others keep theirs";
        PuddleCache.reset();
    }

    static void invalidateMarksLevelPair() {
        PuddleCache.reset();
        Object lv = new Object();
        var b0 = PuddleCache.batch(lv, 2);
        var b1 = PuddleCache.batch(lv, 3);
        var b2 = PuddleCache.batch(lv, 4);
        b0.dirty = b1.dirty = b2.dirty = false;
        PuddleCache.invalidate(lv, 3);
        assert b0.dirty && b1.dirty && !b2.dirty : "clearCachedSquares clears a level pair";
        PuddleCache.invalidate(new Object(), 3);
        PuddleCache.reset();
    }

    static void puddleCacheResetsOnWorldExit() {
        PuddleCache.reset();
        PuddleCache.batch(new Object(), 0);
        PuddleCache.reset();
        assert PuddleCache.batches() == 0;
    }

    // ---- against the game's classes ----

    private static Object newRenderData() throws Exception {
        Class<?> rd = Class.forName("zombie.iso.IsoPuddles$RenderData");
        Constructor<?> c = rd.getDeclaredConstructor();
        c.setAccessible(true);
        return c.newInstance();
    }

    private static Object get(Object o, String f) throws Exception {
        Field x = o.getClass().getDeclaredField(f);
        x.setAccessible(true);
        return x.get(o);
    }

    private static void fill(Random r, float[] a) { for (int i = 0; i < a.length; i++) a[i] = r.nextFloat() * 100 - 20; }

    private static zombie.iso.IsoPuddlesGeometry geometry(Random r, int x, int y, int z) throws Exception {
        var g = new zombie.iso.IsoPuddlesGeometry();
        for (String n : new String[] {"pdne", "pdnw", "pda", "pnon", "x", "y"}) {
            Field f = zombie.iso.IsoPuddlesGeometry.class.getDeclaredField(n);
            f.setAccessible(true);
            fill(r, (float[]) f.get(g));
        }
        Field cf = zombie.iso.IsoPuddlesGeometry.class.getDeclaredField("color");
        cf.setAccessible(true);
        int[] col = (int[]) cf.get(g);
        for (int i = 0; i < 4; i++) col[i] = r.nextInt();
        var sq = new zombie.iso.IsoGridSquare(null, null, x, y, z);
        Field sf = zombie.iso.IsoPuddlesGeometry.class.getDeclaredField("square");
        sf.setAccessible(true);
        sf.set(g, sq);
        return g;
    }

    /** Drives the stock packer for the same frame state the patch gets. */
    private static void frameState(PuddleCache.Fr f) {
        var st = zombie.iso.IsoCamera.frameState;
        st.playerIndex = 0;
        st.camCharacterX = f.charX;
        st.camCharacterY = f.charY;
        var cam = zombie.iso.IsoCamera.cameras[0];
        cam.zoom = 1.0f;
        cam.fixJigglyModelsX = f.jx;
        cam.fixJigglyModelsY = f.jy;
        cam.fixJigglyModelsSquareX = f.jsx;
        cam.fixJigglyModelsSquareY = f.jsy;
    }

    private static PuddleCache.Batch batchOf(zombie.iso.IsoPuddlesGeometry[] gs) throws Exception {
        PuddleCache.bind();
        assert PuddleCache.ready() : "handles bound";
        var b = new PuddleCache.Batch();
        int n = gs.length;
        b.n = n;
        b.geos = gs;
        b.sqs = new zombie.iso.IsoGridSquare[n];
        b.xs = new float[n][]; b.ys = new float[n][]; b.colors = new int[n][];
        b.sx = new int[n]; b.sy = new int[n]; b.sz = new int[n];
        b.block = new float[n * 32];
        for (int i = 0; i < n; i++) {
            var g = gs[i];
            PuddleCache.fixed(b, i, (float[]) get(g, "pdne"), (float[]) get(g, "pdnw"), (float[]) get(g, "pda"), (float[]) get(g, "pnon"),
                (float[]) get(g, "x"), (float[]) get(g, "y"), (int[]) get(g, "color"), (zombie.iso.IsoGridSquare) get(g, "square"));
        }
        return b;
    }

    static void cachedBytesEqualStockPack() {
        try {
            Random r = new Random(7);
            var gs = new zombie.iso.IsoPuddlesGeometry[5];
            for (int i = 0; i < gs.length; i++) gs[i] = geometry(r, r.nextInt(200) - 50, r.nextInt(200) - 50, i % 3);
            var f = new PuddleCache.Fr();
            f.jx = 0.37f; f.jy = -0.62f; f.jsx = 0.125f; f.jsy = -0.25f; f.charX = 123.7f; f.charY = 98.2f;
            frameState(f);
            Object rd = newRenderData();
            Method add = rd.getClass().getDeclaredMethod("addSquare", int.class, zombie.iso.IsoPuddlesGeometry.class, Class.forName("zombie.tileDepth.TileSeamManager$Tiles"));
            add.setAccessible(true);
            for (var g : gs) add.invoke(rd, ((zombie.iso.IsoGridSquare) get(g, "square")).z, g, null);
            float[] stock = (float[]) get(rd, "data");
            var b = batchOf(gs);
            PuddleCache.patch(b, f, -1);
            for (int i = 0; i < gs.length * 32; i++)
                assert Float.floatToRawIntBits(stock[i]) == Float.floatToRawIntBits(b.block[i]) : "slot " + i + " (square " + i / 32 + ", vertex " + (i % 32) / 8 + ", slot " + i % 8 + "): stock " + stock[i] + " cached " + b.block[i];
            // lights off: every vertex colour reads -1
            frameState(f);
            boolean wasDebug = zombie.core.Core.debug;
            zombie.core.Core.debug = true;   // the option reads false outside debug
            zombie.debug.DebugOptions.instance.fboRenderChunk.nolighting.setValue(true);
            Object rd2 = newRenderData();
            for (var g : gs) add.invoke(rd2, ((zombie.iso.IsoGridSquare) get(g, "square")).z, g, null);
            f.noLight = true;
            b = batchOf(gs);
            PuddleCache.patch(b, f, -1);
            float[] stock2 = (float[]) get(rd2, "data");
            zombie.debug.DebugOptions.instance.fboRenderChunk.nolighting.setValue(false);
            zombie.core.Core.debug = wasDebug;
            for (int i = 0; i < gs.length * 32; i++)
                assert Float.floatToRawIntBits(stock2[i]) == Float.floatToRawIntBits(b.block[i]) : "nolighting slot " + i + " stock " + Float.floatToRawIntBits(stock2[i]) + " cached " + Float.floatToRawIntBits(b.block[i]) + " option " + zombie.debug.DebugOptions.instance.fboRenderChunk.nolighting.getValue();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    static void patchAppliesLightsJiggleDepth() {
        try {
            Random r = new Random(11);
            var gs = new zombie.iso.IsoPuddlesGeometry[3];
            for (int i = 0; i < gs.length; i++) gs[i] = geometry(r, 40 + i, 60 - i, 0);
            var b = batchOf(gs);
            var f = new PuddleCache.Fr();
            f.jx = 0.5f; f.jy = 0.25f; f.jsx = 0.0f; f.jsy = 0.0f; f.charX = 50.5f; f.charY = 50.5f;
            PuddleCache.patch(b, f, -1);
            float[] first = b.block.clone();
            // the lights change: only the colour slots move
            int[] col = (int[]) get(gs[1], "color");
            col[2] ^= 0x00ff00ff;
            PuddleCache.patch(b, f, -1);
            for (int i = 0; i < first.length; i++) {
                boolean colour = i % 8 == 6;
                boolean changed = Float.floatToRawIntBits(first[i]) != Float.floatToRawIntBits(b.block[i]);
                assert changed == (colour && i / 32 == 1 && (i % 32) / 8 == 2) : "only square 1 vertex 2's light moved, slot " + i;
            }
            // the jiggle moves: x and y follow it, the depth follows the square jiggle
            float[] before = b.block.clone();
            f.jx = 0.75f; f.jsx = 0.125f;
            PuddleCache.patch(b, f, -1);
            for (int i = 0; i < before.length; i++) {
                int slot = i % 8;
                if (slot == 4) assert b.block[i] - before[i] == 0.25f : "x follows the jiggle";
                if (slot == 5) assert b.block[i] == before[i] : "y did not move";
                if (slot == 7) assert b.block[i] != before[i] : "depth follows the square jiggle";
            }
            // nothing moved: the depth is not computed again (a poisoned slot survives)
            b.block[7] = 12345f;
            PuddleCache.patch(b, f, -1);
            assert b.block[7] == 12345f : "same camera chunk and jiggle: depth kept";
            f.charX = 80.5f;
            PuddleCache.patch(b, f, -1);
            assert b.block[7] != 12345f : "a camera chunk change recomputes it";
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    /** Plan 33 C7: the depth depends on the camera only through its chunk, so a kept depth equals a freshly computed one. */
    static void depthSameAcrossChunk() {
        try {
            Random r = new Random(23);
            var gs = new zombie.iso.IsoPuddlesGeometry[3];
            for (int i = 0; i < gs.length; i++) gs[i] = geometry(r, 40 + 8 * i, 60 - i, i);
            for (boolean caching : new boolean[] {false, true}) {
                var kept = batchOf(gs);
                var f = new PuddleCache.Fr();
                f.caching = caching; f.jsx = 0.125f; f.charX = 48.0f; f.charY = -16.0f;
                PuddleCache.patch(kept, f, -1);
                for (float dx = 0f; dx < 8f; dx += 0.999f)
                    for (float dy = 0f; dy < 8f; dy += 0.999f) {
                        f.charX = 48.0f + dx; f.charY = -16.0f + dy;
                        assert !PuddleCache.depthStale(kept, f) : "in the chunk: " + f.charX + "," + f.charY;
                        var fresh = batchOf(gs);
                        PuddleCache.patch(fresh, f, -1);
                        PuddleCache.patch(kept, f, -1);
                        for (int i = 0; i < 32 * gs.length; i++)
                            assert Float.floatToRawIntBits(fresh.block[i]) == Float.floatToRawIntBits(kept.block[i]) : "slot " + i + " at " + f.charX + "," + f.charY;
                    }
                f.charX = 56.0f; f.charY = -16.0f;
                assert PuddleCache.depthStale(kept, f) : "over the east edge";
                f.charX = 48.0f; f.charY = -16.01f;
                assert PuddleCache.depthStale(kept, f) : "over the north edge";
            }
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    static void fogMaskMatchesStock() {
        FogMask.reset();
        Object map = new Object();
        FogMask.Source world = (m, x, y, z) -> Math.floorMod(x * 31 + y * 17 + z, 5) < 2;
        for (int pass = 0; pass < 2; pass++)   // the second pass answers from the words
            for (int z = -2; z <= 3; z++) for (int x = -20; x < 40; x++) for (int y = -20; y < 40; y++)
                assert FogMask.cached(map, x, y, z, 1, world) == world.covers(map, x, y, z) : x + "," + y + "," + z + " pass " + pass;
        Object other = new Object();
        assert !FogMask.cached(other, 0, 0, 0, 1, (m, x, y, z) -> false) && FogMask.cached(other, 0, 0, 0, 1, (m, x, y, z) -> true) == false : "another chunk map does not read this one's words";
    }

    static void fogMaskRefreshes() {
        FogMask.reset();
        FogMask.frames = 30;
        Object map = new Object();
        boolean[] open = {true};
        FogMask.Source world = (m, x, y, z) -> open[0];
        assert FogMask.cached(map, 9, 9, 1, 100, world);
        open[0] = false;
        assert FogMask.cached(map, 9, 9, 1, 129, world) : "29 frames old: kept";
        assert !FogMask.cached(map, 9, 9, 1, 130, world) : "30 frames old: asked again";
        open[0] = true;
        FogMask.forget(1, 1, 0);   // clearCachedSquares(0) clears levels 0 and 1
        assert FogMask.cached(map, 9, 9, 1, 131, world) : "a cleared level pair is asked again";
        open[0] = false;
        FogMask.forget(1, 1, 2);
        assert FogMask.cached(map, 9, 9, 1, 132, world) : "another pair leaves it";
        FogMask.reset();
    }

    static void fogMaskRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] f = BakeRewrites.fogMask(FastTest.bytes("zombie/iso/weather/fog/ImprovedFog.class"), cl);
        assert f != null : "the span is not found exactly once";
        assert ZombieMemoTest.verified(f) : "the rewritten renderRowsBehind does not verify";
        byte[] c = BakeRewrites.fogMaskClear(FastTest.bytes("zombie/iso/fboRenderChunk/FBORenderLevels.class"), cl);
        assert c != null && ZombieMemoTest.verified(c) : "fogMaskClear";
        assert BakeRewrites.fogMask(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void fogInPlaceRules() {
        int tex = 0x1702, buffer = 0x8D41;
        assert FogPass.inPlaceRefusal(0, 0, tex, tex, 0) == null;
        assert FogPass.inPlaceRefusal(960, 0, tex, tex, 0) != null : "a second player's viewport";
        assert FogPass.inPlaceRefusal(0, 0, buffer, tex, 0) != null && FogPass.inPlaceRefusal(0, 0, tex, buffer, 0) != null;
        assert FogPass.inPlaceRefusal(0, 0, tex, tex, 0x884E) != null : "GL_COMPARE_REF_TO_TEXTURE";
    }

    static void rewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] e = BakeRewrites.puddleEntry(FastTest.bytes(BakeRewrites.CELL + ".class"), cl);
        assert e != null && ZombieMemoTest.verified(e);
        byte[] c = BakeRewrites.puddleClear(FastTest.bytes("zombie/iso/fboRenderChunk/FBORenderLevels.class"), cl);
        assert c != null && ZombieMemoTest.verified(c);
        byte[] pg = BakeRewrites.puddleGeometry(FastTest.bytes("zombie/iso/IsoPuddles.class"), cl);
        assert pg != null && ZombieMemoTest.verified(pg);
        assert BakeRewrites.puddleGeometry(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        assert BakeRewrites.puddleEntry(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null && BakeRewrites.puddleClear(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void reuploadTriggers() {
        assert !PuddleVbo.reupload(false, false, false, false) : "nothing moved: the buffer stays";
        assert PuddleVbo.reupload(true, false, false, false) : "first use / rebuilt";
        assert PuddleVbo.reupload(false, true, false, false) : "a vertex light changed";
        assert PuddleVbo.reupload(false, false, true, false) : "camera tile or square jiggle changed the depth";
        assert PuddleVbo.reupload(false, false, false, true) : "the lighting debug option flipped";
    }

    static void clamp64() {
        assert PuddleVbo.clamp(64) == 64 && PuddleVbo.clamp(65) == 64 && PuddleVbo.clamp(1000) == 64 && PuddleVbo.clamp(3) == 3;
    }

    static void emptyFrameDropped() {
        var plan = new PuddleVbo.Plan();
        assert plan.endLevel() == -1 && plan.lastCount == 0 : "no batches: no command";
        assert PuddleVbo.emptyFrame(0) && !PuddleVbo.emptyFrame(1);
    }

    static void planStartsAreVirtual() {
        var plan = new PuddleVbo.Plan();
        var b = new PuddleCache.Batch();
        plan.level(new PuddleVbo.Seg(b, new float[64], 1, 2));
        plan.level(new PuddleVbo.Seg(b, new float[96], 1, 3));
        int s0 = plan.endLevel();
        plan.level(new PuddleVbo.Seg(b, new float[32], 1, 1));
        int s1 = plan.endLevel();
        assert s0 == PuddleVbo.VBASE && s1 == PuddleVbo.VBASE + 5 : "starts count squares from the virtual base: " + s0 + " " + s1;
        assert plan.at(s0).length == 2 && plan.at(s1).length == 1 && plan.at(7) == null;
    }

    static void jiggleFoldedMatrix() {
        var proj = new org.joml.Matrix4f().setOrtho(100f, 1380f, 820f, 100f, -1f, 1f);
        float jx = 0.37f, jy = -0.62f;
        var folded = PuddleVbo.fold(new org.joml.Matrix4f(proj), jx, jy);
        for (float[] p : new float[][] {{250f, 300f}, {-30f, 99.5f}, {1200f, 700.25f}}) {
            var viaMatrix = new org.joml.Vector4f(p[0], p[1], 0f, 1f).mul(folded);
            var shifted = new org.joml.Vector4f(p[0] + jx, p[1] + jy, 0f, 1f).mul(proj);
            assert Math.abs(viaMatrix.x - shifted.x) < 1e-5f && Math.abs(viaMatrix.y - shifted.y) < 1e-5f : "folded vertex lands where the shifted one does";
        }
    }

    /** What the game thread hands over is a copy: the next frame's patch of the batch's own block must not reach the render thread's data. */
    static void segFreezesBlock() {
        try {
            Random r = new Random(5);
            var gs = new zombie.iso.IsoPuddlesGeometry[2];
            for (int i = 0; i < gs.length; i++) gs[i] = geometry(r, 10 + i, 20, 0);
            var b = batchOf(gs);
            var f = new PuddleCache.Fr();
            f.charX = 30.5f; f.charY = 30.5f;
            var stock = PuddleVbo.relight;
            PuddleVbo.relight = (g, p) -> { };   // the lights are the test's own
            try {
            var s1 = PuddleVbo.seg(b, f, 0);
            assert s1.version == 1 && s1.n == 2 && s1.snap.length == 64;
            var s2 = PuddleVbo.seg(b, f, 0);
            assert s2.version == 1 && s2.snap == s1.snap : "nothing moved: the same frozen block, no new upload";
            ((int[]) get(gs[0], "color"))[1] ^= 1;
            var s3 = PuddleVbo.seg(b, f, 0);
            assert s3.version == 2 && s3.snap != s1.snap : "a light moved: a new block, the old one untouched";
            f.charX = 31.5f;
            assert PuddleVbo.seg(b, f, 0).version == 2 : "another tile of the same chunk: the depth is the same, no upload";
            f.charX = 32.5f;
            var s4 = PuddleVbo.seg(b, f, 0);
            assert s4.version == 3 : "a camera chunk change re-uploads (depth)";
            } finally { PuddleVbo.relight = stock; }
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    // ---- fogPass ----

    /** A record as ImprovedFogDrawer.addRectangle writes it: 14 floats and the row int. */
    private static java.nio.ByteBuffer record(float... f14) {
        var b = java.nio.ByteBuffer.allocate(FogPass.RECORD_BYTES * 2);
        for (int r = 0; r < 2; r++) {
            for (float v : f14) b.putFloat(v + r);
            b.putInt(3);
        }
        b.flip();
        return b;
    }

    static void fogRectPacking() {
        // x0 y0 x1 y1 u0 v0 u1 v1 d0 d1 d2 d3 cameraInfo.w screenInfo.w
        var rb = record(10.9f, 20.5f, 110.2f, 220.7f, 0f, 0f, 1f, 1f, 0.1f, 0.2f, 0.3f, 0.4f, 0.75f, 0.5f);
        float[] out = new float[2 * 4 * FogPass.VERTEX_FLOATS];
        FogPass.pack(rb, 1, out, 0);
        int at = 0;
        float[][] corner = {{11.9f, 21.5f}, {111.2f, 21.5f}, {111.2f, 221.7f}, {11.9f, 221.7f}};
        float[] depth = {1.1f, 1.2f, 1.3f, 1.4f};
        for (int v = 0; v < 4; v++, at += FogPass.VERTEX_FLOATS) {
            assert out[at] == corner[v][0] && out[at + 1] == corner[v][1] : "corner " + v;
            assert out[at + 2] == depth[v] : "depth " + v;
            // rectangleInfo as the stock sets it: the corner and the size, each cut to a whole number
            assert out[at + 3] == 11f && out[at + 4] == 21f && out[at + 5] == 99f && out[at + 6] == 200f : "rectangleInfo " + out[at + 3] + " " + out[at + 4] + " " + out[at + 5] + " " + out[at + 6];
            assert out[at + 7] == 1.5f && out[at + 8] == 1.75f : "screenInfo.w and cameraInfo.w travel with the rectangle";
        }
        FogPass.pack(rb, 0, out, 4 * FogPass.VERTEX_FLOATS);
        assert out[4 * FogPass.VERTEX_FLOATS] == 10.9f && out[4 * FogPass.VERTEX_FLOATS + 3] == 10f : "record 0";
    }

    static void fogScaleClamp() {
        assert FogPass.clampScale(10) == 25 && FogPass.clampScale(25) == 25 && FogPass.clampScale(60) == 60 && FogPass.clampScale(100) == 100 && FogPass.clampScale(500) == 100;
        assert FogPass.scaled(2560, 25) == 640 && FogPass.scaled(1440, 25) == 360 && FogPass.scaled(2560, 100) == 2560 && FogPass.scaled(2, 25) == 1 && FogPass.scaled(1, 10) == 1;
    }

    static void fogFallbackLatched() {
        assert !FogPass.latched();
        FogPass.fail("test");
        assert FogPass.latched() : "one failure puts the stock drawer back";
        assert !FogPass.render(null) : "latched: the stock drawer runs, and nothing is touched";
        try {
            var f = FogPass.class.getDeclaredField("broken");
            f.setAccessible(true);
            f.setBoolean(null, false);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    static void fogRewrite() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] f = BakeRewrites.fogEntry(FastTest.bytes("zombie/iso/weather/fog/ImprovedFogDrawer.class"), cl);
        assert f != null && ZombieMemoTest.verified(f);
        assert BakeRewrites.fogEntry(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }

    static void movedSquaresRebuild() {
        try {
            Random r = new Random(9);
            var gs = new zombie.iso.IsoPuddlesGeometry[2];
            for (int i = 0; i < gs.length; i++) gs[i] = geometry(r, 5 + i, 6, 0);
            var b = batchOf(gs);
            assert b.sqs.length == 2 && !PuddleCache.moved(b) : "same squares: kept";
            java.lang.reflect.Field sf = zombie.iso.IsoPuddlesGeometry.class.getDeclaredField("square");
            sf.setAccessible(true);
            sf.set(gs[1], null);   // what clearPuddles does when a chunk is recycled
            assert PuddleCache.moved(b) : "a geometry that lost its square: rebuilt, not lit";
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
