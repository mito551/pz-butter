package pzbutter;

import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import zombie.core.Styles.Style;
import zombie.core.Styles.TransparentStyle;
import zombie.core.opengl.ShaderUniformSetter;
import zombie.core.textures.TextureDraw;

/** tileVertexDepth: which draws are left out, what is run instead, the numbers at the corners, the game's shader texts and the rewrite. */
public final class TileVertexDepthTest {
    private TileVertexDepthTest() {}

    private static final int STOCK = 7, OWN = 70;
    private static final Style STYLE = TransparentStyle.instance;

    private static TextureDraw op(TextureDraw.Type type) { TextureDraw d = new TextureDraw(); d.type = type; return d; }

    private static TextureDraw tile(int id, float near, float blend, float far) {
        ShaderUniformSetter u = ShaderUniformSetter.uniform1f(1, near);
        u.setNext(ShaderUniformSetter.uniform1i(2, 1)).setNext(ShaderUniformSetter.uniform1f(3, blend)).setNext(ShaderUniformSetter.uniform1f(4, far));
        TextureDraw d = new TextureDraw();
        TextureDraw.StartShader(d, id, u);
        return d;
    }

    /** What the rewritten add does with a list: "own", "stock" (a start), the type of another draw, "quad near far" with the depths at all corners. */
    private static List<String> play(TextureDraw... list) {
        List<String> out = new ArrayList<>();
        TileVertexDepth.stock = (ring, d, prev, style) -> { assert TileVertexDepth.step(ring, d, prev, style) == d : "the game's own start runs untouched"; out.add("stock"); };
        TextureDraw prev = null;
        for (TextureDraw d : list) {
            TextureDraw go = TileVertexDepth.step("ring", d, prev, STYLE);
            TextureDraw before = TileVertexDepth.before(prev);
            prev = d;
            if (go == null) continue;
            if (go.type == TextureDraw.Type.glDraw) {
                FloatBuffer f = FloatBuffer.allocate(80);
                f.position(9 + 36);
                TileVertexDepth.written(f);
                assert f.position() == 45 : "the write position stays";
                String s = "quad " + f.get(9 + 7) + " " + f.get(9 + 8) + (before != null && before.type == TextureDraw.Type.glDraw ? " joined" : "");
                for (int i = 0; i < 80; i++) {
                    int k = i - 9, c = k % 9;
                    float want = k < 0 || k >= 36 || c < 7 ? 0 : f.get(9 + c);
                    assert f.get(i) == want : "only the third coordinate of the four corners is written: " + i;
                }
                out.add(s);
            } else out.add(go.type == TextureDraw.Type.StartShader ? go.a == OWN ? "own" : "start " + go.a : go.type.name());
        }
        return out;
    }

    private static void check(String what, List<String> want, TextureDraw... list) {
        List<String> got = play(list);
        assert got.equals(want) : what + ": " + got;
        assert play(list).equals(want) : what + ", the same list replayed";
    }

    public static void run() throws Exception {
        boolean was = TileVertexDepth.guard.on;
        var programs = TileVertexDepth.programs;
        var stock = TileVertexDepth.stock;
        try {
            TileVertexDepth.guard.on = true;
            var p = new TileVertexDepth.Prog(STOCK, 1, 2, 3, 4, OWN);
            TileVertexDepth.programs = id -> id == STOCK ? p : null;
            var quad = TextureDraw.Type.glDraw;
            check("tiles share a start", List.of("own", "quad 0.5 0.25", "quad 0.75 0.5 joined"), tile(STOCK, .5f, .5f, .25f), op(quad), tile(STOCK, .75f, .75f, .5f), op(quad));
            check("two starts in a row, the last counts", List.of("own", "quad 0.5 0.25", "quad 0.125 0.0 joined"),
                tile(STOCK, .5f, .5f, .25f), op(quad), tile(STOCK, .75f, .75f, .5f), tile(STOCK, .125f, .125f, 0f), op(quad));
            check("a GL state between tiles", List.of("own", "quad 0.5 0.25", "glDepthMask", "quad 0.75 0.5"),
                tile(STOCK, .5f, .5f, .25f), op(quad), op(TextureDraw.Type.glDepthMask), tile(STOCK, .75f, .75f, .5f), op(quad));
            check("a model gets the game's shader back", List.of("own", "quad 0.5 0.25", "stock", "DrawModel", "own", "quad 0.75 0.5"),
                tile(STOCK, .5f, .5f, .25f), op(quad), op(TextureDraw.Type.DrawModel), tile(STOCK, .75f, .75f, .5f), op(quad));
            check("another shader ends it", List.of("own", "start 9", "quad 0.0 0.0"), tile(STOCK, .5f, .5f, .25f), tile(9, .5f, .5f, .25f), op(quad));
            check("a start with other numbers is stock", List.of("start 7", "quad 0.0 0.0"), tile(STOCK, .5f, .6f, .25f), op(quad));
            check("nothing before the first tile", List.of("quad 0.0 0.0", "DrawModel"), op(quad), op(TextureDraw.Type.DrawModel));
            var skipped = op(TextureDraw.Type.DrawModel);
            play(tile(STOCK, .5f, .5f, .25f));
            assert TileVertexDepth.step("ring", skipped, null, null) == skipped : "a draw without a style is the game's to skip";
            assert play(op(quad)).equals(List.of("quad 0.0 0.0")) : "a new list starts clean";
            TileVertexDepth.guard.on = false;
            check("off: stock", List.of("start 7", "quad 0.0 0.0", "start 7"), tile(STOCK, .5f, .5f, .25f), op(quad), tile(STOCK, .5f, .5f, .25f));
        } finally { TileVertexDepth.guard.on = was; TileVertexDepth.programs = programs; TileVertexDepth.stock = stock; }

        var unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Object ring = ((sun.misc.Unsafe) unsafeField.get(null)).allocateInstance(zombie.core.SpriteRenderer.RingBuffer.class);
        try { TileVertexDepth.stock.add(ring, op(TextureDraw.Type.DrawModel), null, null); }   // the real call: the game's add leaves a draw without a style out
        catch (Throwable t) { throw new AssertionError("the game's own add can be called", t); }

        String game = System.getenv("PZ_GAME");
        if (game != null && Files.isDirectory(Path.of(game, "media", "shaders"))) {
            Path s = Path.of(game, "media", "shaders");
            for (String[] f : new String[][] {{"tileWithDepth.vert", "0ffec3fa1a65"}, {"tileWithDepth.frag", "fcef0a1d905e"}, {"opaqueWithDepth.vert", "0ffec3fa1a65"}, {"opaqueWithDepth.frag", "d2981cf5f8b0"}})
                assert TileVertexDepth.hash(Files.readString(s.resolve(f[0]))).equals(f[1]) : "the game changed its shader " + f[0] + ": compare ours with it";
        }
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] out = TileVertexDepth.Weave.rewrite(FastTest.bytes(TileVertexDepth.CLS + ".class"), cl);
        assert out != null && FastTransform.verifyError(out, cl) == null : "the rewrite fits the game class";
    }
}
