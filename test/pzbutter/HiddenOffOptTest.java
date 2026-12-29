package pzbutter;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import gnu.trove.list.array.TIntArrayList;
import zombie.core.textures.*;
import zombie.inventory.ItemContainer;
import zombie.iso.LotHeader;
import zombie.iso.MapFiles;
import zombie.worldMap.*;
import zombie.worldMap.styles.*;

/**
 * Differential oracle and regression tests for the hidden-off optimizations and bug fixes:
 * deadBodyFast O(1) transitions, translatorFast direct-empty rollback + copyMedia once,
 * xmlDirect standaloneBytes vs XML semantics, itemTexKept Key vs ingredients + SmartRelease ownership,
 * shadowBatch affine + pure-translation fast path vs JOML Matrix4f, metaGridBounds postLoadFast vs stock MapFiles.postLoad,
 * fogPass/rainTilesInstanced direct-buffer packing parity, tileDepthCache 64-bit empty-tile skip round-trip,
 * luaPrecompile fused ASCII+UTF-8 readFileAndKey vs preKey, handoffBorderBits cancellation,
 * frameThreadsAuto BatchPay convergence, worldMapFilterReuse on real Drawer, and carryWeightShare parallel slots.
 */
public final class HiddenOffOptTest {
    private HiddenOffOptTest() {}

    private static sun.misc.Unsafe unsafe() throws Exception {
        Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return (sun.misc.Unsafe) f.get(null);
    }

    @SuppressWarnings("unchecked")
    private static <T> T alloc(sun.misc.Unsafe u, Class<T> c) throws Exception { return (T) u.allocateInstance(c); }

    private static void setField(Object o, Class<?> c, String n, Object v) throws Exception {
        Field f = c.getDeclaredField(n);
        f.setAccessible(true);
        f.set(o, v);
    }

    public static void run() throws Exception {
        deadBodyTransitions();
        translatorRollbackAndCopyOnce();
        xmlStandaloneBytes();
        itemTexKeyAndOwnership();
        shadowBatchAffineOracle();
        metaGridPostLoadOracle();
        directBufferPackingParity();
        depthPagesEmptyTileOracle();
        luaReadFileAndKeyOracle();
        borderBitsCancellation();
        batchPayConvergence();
        mapFilterReuseRealDrawer();
        carryWeightParallelSlots();
        System.out.println("HiddenOffOptTest ok");
    }

    private static void deadBodyTransitions() {
        DeadBodyFast.resetForTest();
        // Starts conservative (hasFakeDead=true): first pass must run, then reconcile(false) enables O(1) skips.
        assert !DeadBodyFast.skipCached(10) : "first minute always runs";
        assert !DeadBodyFast.skipCached(10) : "before reconcile, conservative hasFakeDead=true";
        DeadBodyFast.reconcileForTest(false);
        assert DeadBodyFast.skipCached(10) : "after reconcile(false), same minute skips in O(1)";
        // A fake-dead corpse arrives mid-minute -> must immediately stop skipping.
        boolean prev = DeadBodyFast.guard.on;
        DeadBodyFast.guard.on = true;
        try {
            DeadBodyFast.noteFakeDead(true);
            assert !DeadBodyFast.skipCached(10) : "fake-dead arrival disables skip immediately";
            DeadBodyFast.reconcileForTest(false);
            assert DeadBodyFast.skipCached(10) : "waking fake-dead re-enables skip after pass";
            assert !DeadBodyFast.skipCached(11) : "new game minute runs pass";
        } finally {
            DeadBodyFast.guard.on = prev;
            DeadBodyFast.resetForTest();
        }
    }

    private static void translatorRollbackAndCopyOnce() throws Exception {
        Path dir = Files.createTempDirectory("pzb-trans-test");
        Path en = dir.resolve("media/lua/shared/Translate/EN");
        Files.createDirectories(en);
        Files.writeString(en.resolve("Good.json"), "{\"a\": \"hello\", \"b\": \"line\\n\\u0041\"}");
        Files.writeString(en.resolve("Dup.json"), "{\"a\": \"one\", \"a\": \"two\"}");
        Files.writeString(en.resolve("Bad.json"), "{\"a\": \"one\", \"b\": 123}");
        boolean prev = TranslatorFast.guard.on;
        TranslatorFast.guard.on = true;
        try {
            TranslatorFast.reset();
            Map<String, String> good = new HashMap<>();
            assert TranslatorFast.fill(dir.toString(), "Good", good, "EN", Function.identity());
            assert "hello".equals(good.get("a")) && "line\nA".equals(good.get("b")) && good.size() == 2;
            // Duplicate key in empty target must roll back completely to empty and return false for stock fallback.
            Map<String, String> dup = new HashMap<>();
            assert !TranslatorFast.fill(dir.toString(), "Dup", dup, "EN", Function.identity());
            assert dup.isEmpty() : "duplicate key rollback left entries: " + dup;
            // Non-string value in empty target must roll back completely to empty and return false.
            Map<String, String> bad = new HashMap<>();
            assert !TranslatorFast.fill(dir.toString(), "Bad", bad, "EN", Function.identity());
            assert bad.isEmpty() : "malformed JSON rollback left entries: " + bad;
            // A name in another case is found where the file system finds it, and is simply absent where it does not.
            Map<String, String> other = new HashMap<>();
            assert TranslatorFast.fill(dir.toString(), "good", other, "EN", Function.identity());
            assert other.size() == (Files.exists(en.resolve("good.json")) ? 2 : 0) : other;
            // Missing category in existing dir returns true (handled as absent) without throwing.
            assert TranslatorFast.fill(dir.toString(), "NonExistent", new HashMap<>(), "EN", Function.identity());
        } finally {
            TranslatorFast.guard.on = prev;
            TranslatorFast.reset();
            try (var w = Files.walk(dir)) { w.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
    }

    private static void xmlStandaloneBytes() throws Exception {
        String[] cases = {
            "<animNode><m_Name>Idle</m_Name></animNode>",
            "<animNode x_extends=\"base.xml\"></animNode>",
            "<animNode x_include=\"other.xml\"/>",
            "<animNode x_extends=\"   \"/>",
            "<!-- x_extends=\"foo\" --><animNode/>",
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<animNode><child x_extends=\"inner\"/></animNode>"
        };
        for (String xml : cases) {
            byte[] b = xml.getBytes(StandardCharsets.UTF_8);
            int fast = XmlDirect.standaloneBytes(b, b.length);
            boolean oracle = XmlDirect.standalone(new java.io.ByteArrayInputStream(b));
            assert fast != -1 && (fast == 1) == oracle : "mismatch on " + xml + ": fast=" + fast + " oracle=" + oracle;
        }
        byte[] utf16 = new byte[] {(byte) 0xFF, (byte) 0xFE, '<', 0, 'a', 0, '/', 0, '>', 0};
        assert XmlDirect.standaloneBytes(utf16, utf16.length) == -1 : "UTF-16 BOM must fall back to StAX";
    }

    private static void itemTexKeyAndOwnership() throws Exception {
        sun.misc.Unsafe u = unsafe();
        Class<?> privCls = Class.forName("zombie.asset.Asset$PRIVATE");
        Texture t1 = makeReadyTex(u, privCls), t2 = makeReadyTex(u, privCls), mask = makeReadyTex(u, privCls);
        ArrayList<TextureCombinerCommand> cmdsA = new ArrayList<>(), cmdsB = new ArrayList<>(), cmdsDiff = new ArrayList<>();
        TextureCombinerCommand a1 = new TextureCombinerCommand(); a1.tex = t1; a1.w = 128; a1.h = 128;
        TextureCombinerCommand a2 = new TextureCombinerCommand(); a2.tex = t2; a2.mask = mask; a2.w = 128; a2.h = 128;
        a2.shaderParams = new ArrayList<>(List.of(new TextureCombinerShaderParam("alpha", 0.5f, 0.5f)));
        cmdsA.add(a1); cmdsA.add(a2);
        cmdsB.add(a1); cmdsB.add(a2);
        TextureCombinerCommand d2 = new TextureCombinerCommand(); d2.tex = t2; d2.mask = mask; d2.w = 128; d2.h = 128;
        d2.shaderParams = new ArrayList<>(List.of(new TextureCombinerShaderParam("alpha", 0.6f, 0.6f)));
        cmdsDiff.add(a1); cmdsDiff.add(d2);

        ItemTexCache.Key p1 = new ItemTexCache.Key(4, 8), p2 = new ItemTexCache.Key(4, 8);
        assert p1.fill(cmdsA) && p2.fill(cmdsB);
        ItemTexCache.Key k1 = p1.snapshot(), k2 = p2.snapshot();
        assert k1.equals(k2) && k1.hashCode() == k2.hashCode() : "identical commands produce equal keys";
        assert Objects.equals(ItemTexCache.ingredients(cmdsA), ItemTexCache.ingredients(cmdsB));
        assert p2.fill(cmdsDiff);
        assert !k1.equals(p2) : "different shaderParam value must not match";
        // Rolled range (min != max) must be rejected by both Key.fill and ingredients.
        TextureCombinerCommand roll = new TextureCombinerCommand(); roll.tex = t1;
        roll.shaderParams = new ArrayList<>(List.of(new TextureCombinerShaderParam("r", 0.1f, 0.9f)));
        ArrayList<TextureCombinerCommand> cmdsRoll = new ArrayList<>(List.of(roll));
        assert !p1.fill(cmdsRoll) && ItemTexCache.ingredients(cmdsRoll) == null;
        assert !ItemTexCache.isOwned(t1) : "unregistered texture is not owned";
        // Viewpoint draws items itself and gives the picture back to the game's pool: a kept one must stay out of it, or the next item is painted over it.
        ItemTexCache.keep(k1, mask);
        assert DeliveryPatches.CompositeRelease.enter(mask) : "a kept picture is not given back to the pool, whoever asks";
        assert !DeliveryPatches.CompositeRelease.enter(t2) : "any other picture is";
    }

    private static Texture makeReadyTex(sun.misc.Unsafe u, Class<?> privCls) throws Exception {
        Texture t = alloc(u, Texture.class);
        TextureID id = alloc(u, TextureID.class);
        Object pt = alloc(u, privCls), pid = alloc(u, privCls);
        setField(pt, privCls, "currentState", zombie.asset.Asset.State.READY);
        setField(pid, privCls, "currentState", zombie.asset.Asset.State.READY);
        setField(t, zombie.asset.Asset.class, "priv", pt);
        setField(id, zombie.asset.Asset.class, "priv", pid);
        setField(t, Texture.class, "dataid", id);
        return t;
    }

    private static void shadowBatchAffineOracle() {
        Random r = new Random(77);
        float worst = 0f;
        for (int i = 0; i < 5000; i++) {
            Matrix4f base = shadowMat(r.nextFloat(-50, 50), r.nextFloat(-50, 50), 0f, 0f, 0f);
            boolean sloped = (i % 5) == 0;
            Matrix4f own = shadowMat(r.nextFloat(-50, 50), r.nextFloat(-50, 50), r.nextInt(3) - 1,
                sloped ? r.nextFloat(-0.4f, 0.4f) : 0f, sloped ? r.nextFloat(-0.4f, 0.4f) : 0f);
            ShadowBatch.setBase(base);
            ShadowBatch.nextMatrix(own);
            float x = r.nextFloat(-3, 3), y = r.nextFloat(-0.5f, 0.5f), z = r.nextFloat(-3, 3);
            Vector3f expected = own.transformPosition(x, y, z, new Vector3f());
            Vector3f got = base.transformPosition(
                ShadowBatch.movedX(x, y, z), ShadowBatch.movedY(x, y, z), ShadowBatch.movedZ(x, y, z), new Vector3f());
            worst = Math.max(worst, Math.max(Math.abs(expected.x - got.x), Math.max(Math.abs(expected.y - got.y), Math.abs(expected.z - got.z))));
        }
        assert worst * 1920f < 0.01f : "shadowBatch affine oracle drift: " + worst * 1920f + " px";
    }

    private static Matrix4f shadowMat(float dx, float dy, float dz, float sx, float sy) {
        Matrix4f m = new Matrix4f().scaling(1.5f / 128f).rotate((float) (Math.PI / 6), 1, 0, 0)
            .rotate((float) (Math.PI * 3 / 4), 0, 1, 0).translate(-dx, dz * 2.44949f, -dy)
            .scale(-1, 1, -1).translate(0, -0.72f, 0);
        if (sx != 0f) m.rotate(sx, 1, 0, 0);
        if (sy != 0f) m.rotate(sy, 0, 0, 1);
        return m;
    }

    private static void metaGridPostLoadOracle() {
        Random r = new Random(19);
        boolean prev = MetaGridBounds.guard.on;
        MetaGridBounds.guard.on = true;
        try {
            for (int round = 0; round < 10; round++) {
                MapFiles stock = new MapFiles("a", "a", "a", 0);
                MapFiles fast = new MapFiles("a", "a", "a", 0);
                int x0 = r.nextInt(30), y0 = r.nextInt(30), w = 1 + r.nextInt(25), h = 1 + r.nextInt(25);
                stock.minX = fast.minX = x0; stock.maxX = fast.maxX = x0 + w - 1;
                stock.minY = fast.minY = y0; stock.maxY = fast.maxY = y0 + h - 1;
                for (int y = y0; y < y0 + h; y++) {
                    for (int x = x0; x < x0 + w; x++) {
                        if (r.nextInt(3) != 0) continue;
                        String k = String.format("%d_%d.lotheader", x, y);
                        stock.infoHeaders.put(k, new LotHeader(x, y));
                        fast.infoHeaders.put(k, new LotHeader(x, y));
                    }
                }
                stock.postLoad();
                assert MetaGridBounds.postLoadFast(fast);
                assert stock.minCell300X == fast.minCell300X && stock.maxCell300X == fast.maxCell300X
                    && stock.minCell300Y == fast.minCell300Y && stock.maxCell300Y == fast.maxCell300Y;
                for (int y = 0; y < h; y++) for (int x = 0; x < w; x++)
                    assert stock.bgHasCell.getValue(x, y) == fast.bgHasCell.getValue(x, y) : "bgHasCell mismatch";
                int w3 = stock.maxCell300X - stock.minCell300X + 1, h3 = stock.maxCell300Y - stock.minCell300Y + 1;
                for (int y = 0; y < h3; y++) for (int x = 0; x < w3; x++)
                    assert stock.bgHasCell300.getValue(x, y) == fast.bgHasCell300.getValue(x, y) : "bgHasCell300 mismatch";
            }
        } finally { MetaGridBounds.guard.on = prev; }
    }

    private static void directBufferPackingParity() {
        Random r = new Random(33);
        int n = 16;
        ByteBuffer fogRb = ByteBuffer.allocateDirect(n * FogPass.RECORD_BYTES).order(ByteOrder.nativeOrder());
        for (int i = 0; i < n * FogPass.RECORD_BYTES / 4; i++) fogRb.putFloat(i * 4, r.nextFloat(-200, 200));
        float[] fogArr = new float[n * 36];
        FloatBuffer fogBuf = ByteBuffer.allocateDirect(n * 36 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (int i = 0; i < n; i++) {
            FogPass.pack(fogRb, i, fogArr, i * 36);
            FogPass.packToBuf(fogRb, i, fogBuf, i * 36);
        }
        for (int i = 0; i < fogArr.length; i++)
            assert Float.floatToRawIntBits(fogArr[i]) == Float.floatToRawIntBits(fogBuf.get(i)) : "FogPass mismatch at " + i;

        ByteBuffer rainRb = ByteBuffer.allocateDirect(n * 48).order(ByteOrder.nativeOrder());
        for (int i = 0; i < n * 12; i++) rainRb.putFloat(i * 4, r.nextFloat(-100, 100));
        float[] rainArr = new float[n * 32];
        FloatBuffer rainBuf = ByteBuffer.allocateDirect(n * 32 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (int i = 0; i < n; i++) {
            RainInstanced.quad(rainRb, i * 48, 0.1f, 0.2f, 0.8f, 0.9f, rainArr, i * 32);
            RainInstanced.quadToBuf(rainRb, i * 48, 0.1f, 0.2f, 0.8f, 0.9f, rainBuf, i * 32);
        }
        for (int i = 0; i < rainArr.length; i++)
            assert Float.floatToRawIntBits(rainArr[i]) == Float.floatToRawIntBits(rainBuf.get(i)) : "RainInstanced mismatch at " + i;
    }

    private static void depthPagesEmptyTileOracle() {
        int cols = 4, rows = 3, tw = 16, th = 16;
        ByteBuffer img = ByteBuffer.allocateDirect(cols * tw * rows * th * 4).order(ByteOrder.LITTLE_ENDIAN);
        Random r = new Random(41);
        for (int t = 0; t < cols * rows; t++) {
            if (t % 3 != 0) continue; // leave 2/3 completely empty
            int left = (t % cols) * tw, top = (t / cols) * th;
            for (int y = 0; y < th; y++) for (int x = 0; x < tw; x++) {
                int a = r.nextInt(4) == 0 ? 0 : 0xFF;
                int b = (x == 0 && y == 0) ? 0 : r.nextInt(256); // test solidZero at (0,0)
                int px = (a << 24) | (b << 16) | (b << 8) | b;
                img.putInt(((top + y) * (cols * tw) + left + x) * 4, px);
            }
        }
        DepthPages.Page p = DepthPages.of(img, cols * tw, rows * th, tw, th);
        byte[] packed = DepthPages.pack(p);
        DepthPages.Page back = DepthPages.unpack(packed, tw * th);
        assert back != null && Arrays.equals(p.full(), back.full()) && Arrays.equals(p.pixels(), back.pixels()) && Arrays.equals(p.solidZero(), back.solidZero());
        int[] out = new int[tw * th];
        int at = 0, zero = 0;
        for (int t = 0; t < back.full().length; t++) {
            int left = (t % cols) * tw, top = (t / cols) * th;
            if (!back.full()[t]) {
                for (int y = 0; y < th; y++) for (int x = 0; x < tw; x++)
                    assert (img.getInt(((top + y) * (cols * tw) + left + x) * 4) >>> 24) == 0 : "missed solid pixel in empty tile";
            } else {
                zero = DepthPages.colours(back, at, zero, out);
                at += out.length;
                for (int y = 0, i = 0; y < th; y++) for (int x = 0; x < tw; x++, i++) {
                    int orig = img.getInt(((top + y) * (cols * tw) + left + x) * 4);
                    int want = (orig >>> 24) == 0 ? 0 : (0xFF000000 | (((orig >>> 16) & 255) * 0x010101));
                    assert out[i] == want : "colour mismatch at tile " + t + " pixel " + i;
                }
            }
        }
    }

    private static void luaReadFileAndKeyOracle() throws Exception {
        Path tmp = Files.createTempDirectory("pzb-lua-key");
        try {
            String[] samples = {
                "local x = 1\nfunction foo(a) return a + x end\n",
                "-- UTF-8 comment: café naïve 日本語\nlocal s = 'αβγ'\n",
                ""
            };
            char[][] outChars = new char[1][];
            int[] outLen = new int[1];
            for (int i = 0; i < samples.length; i++) {
                File f = tmp.resolve("sample_" + i + ".lua").toFile();
                Files.writeString(f.toPath(), samples[i], StandardCharsets.UTF_8);
                String gotKey = LuaPrecompile.readFileAndKey(f, outChars, outLen);
                char[] refChars = samples[i].toCharArray();
                String wantKey = LuaPrecompile.preKey(f.getName(), refChars, refChars.length);
                assert gotKey.equals(wantKey) : "key mismatch: " + gotKey + " vs " + wantKey;
                assert outLen[0] == refChars.length && Arrays.equals(outChars[0], 0, outLen[0], refChars, 0, refChars.length);
            }
        } finally {
            try (var w = Files.walk(tmp)) { w.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
    }

    private static void borderBitsCancellation() throws Exception {
        BorderBits.Job j = new BorderBits.Job(0, 0, -2, 5);
        j.cancelled = true;
        BorderBits.compute(j);
        assert !j.done : "cancelled job must not publish done=true";
    }

    private static void batchPayConvergence() {
        BatchPay.Pay[] table = BatchPay.table();
        BatchPay.Pay pay = table[BatchPay.bucket(256)];
        int timed = 0;
        for (int i = 0; i < 1000; i++) {
            int d = pay.decide();
            boolean w = (d & 1) != 0;
            if ((d & 2) != 0) {
                timed++;
                // Make single-thread (w=false) much faster than workers (w=true) -> must converge to way=0
                pay.finishTimed(w, w ? 500_000L : 50_000L, 256);
            }
        }
        assert timed < 100 : "steady-state calls should skip nanoTime on >90% of calls, timed=" + timed;
        assert pay.way == 0 : "should converge to faster single-thread path, way=" + pay.way;
    }

    private static void mapFilterReuseRealDrawer() throws Exception {
        sun.misc.Unsafe u = unsafe();
        WorldMapRenderer.Drawer d = alloc(u, WorldMapRenderer.Drawer.class);
        WorldMapRenderer renderer = alloc(u, WorldMapRenderer.class);
        setField(d, WorldMapRenderer.Drawer.class, "renderer", renderer);
        d.zoomF = 12.0f;
        TIntArrayList xy = new TIntArrayList(); xy.add(10); xy.add(20);
        setField(d, WorldMapRenderer.Drawer.class, "rasterizeXy", xy);
        WorldMapStyle style = new WorldMapStyle();
        setField(d, WorldMapRenderer.Drawer.class, "style", style);
        WorldMap wm = new WorldMap();
        setField(d, WorldMapRenderer.Drawer.class, "worldMap", wm);
        boolean prev = MapFilterReuse.guard.on;
        MapFilterReuse.guard.on = true;
        try {
            MapFilterReuse.reset();
            long k1 = MapFilterReuse.keySafe(d);
            assert MapFilterReuse.guard.on : "keySafe must not throw IllegalAccessError on private WorldMapRenderer.visited";
            assert !MapFilterReuse.reuseWithKey(d, k1) : "cold miss";
            MapFilterReuse.sorted(d, k1);
            assert MapFilterReuse.reuseWithKey(d, k1) : "immediate hit";
            d.zoomF = 13.0f;
            long k2 = MapFilterReuse.keySafe(d);
            assert k2 != k1 && !MapFilterReuse.reuseWithKey(d, k2) : "zoom change invalidates";
        } finally {
            MapFilterReuse.guard.on = prev;
            MapFilterReuse.reset();
        }
    }

    private static void carryWeightParallelSlots() {
        ItemContainer ic = new ItemContainer();
        boolean prev = CarryWeight.guard.on;
        long prevFrame = FrameClock.frameStartNs;
        CarryWeight.guard.on = true;
        try {
            FrameClock.frameStartNs = 1_000_000_000L;
            float w1 = CarryWeight.of(ic);
            float w2 = CarryWeight.of(ic);
            FrameClock.frameStartNs = 1_300_000_000L; // > KEEP_NS -> refresh in place
            float w3 = CarryWeight.of(ic);
            assert w1 == w2 && w2 == w3 && w1 == ic.getCapacityWeight();
        } finally {
            CarryWeight.guard.on = prev;
            FrameClock.frameStartNs = prevFrame;
        }
    }
}
