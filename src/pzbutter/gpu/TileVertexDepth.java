package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.nio.FloatBuffer;
import java.util.concurrent.atomic.LongAdder;
import zombie.core.SceneShaderStore;
import zombie.core.SpriteRenderer;
import zombie.core.Styles.Style;
import zombie.core.opengl.Shader;
import zombie.core.opengl.ShaderProgram;
import zombie.core.opengl.ShaderUniformSetter;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.tileDepth.TileDepthShader;

/**
 * tileVertexDepth: the game starts the tile shader again for every map tile it draws, only to hand it that tile's near and far depth, and
 * each start also ends the batch. Here the two numbers travel with the tile's corners, in the third texture coordinate, which these two
 * shaders do not use; two shaders of our own read them there. A tile after a tile then needs no start, and tiles that share both pictures
 * (floors on one sheet) become one draw call.
 *
 * <p>All of it happens where the render thread turns the list of draws into batches ({@code RingBuffer.add}); the list itself is only read,
 * because the game replays it when no new one is ready. Before anything that could rely on the game's own tile shader being bound (a model,
 * another drawer), the last tile's start is run as the game would have. Render thread only.
 */
@On(Threads.Kind.ANY)
public final class TileVertexDepth {
    private TileVertexDepth() {}

    public static final Guard guard = Guard.auto("tileVertexDepth");
    static final String CLS = "zombie/core/SpriteRenderer$RingBuffer";
    static final int VERTEX_FLOATS = 9, DEPTH_AT = 7;   // position 2, picture 2, colour 1, depth picture 2, third coordinate 2

    private static final LongAdder STARTS = Work.counter("tileVertexDepthStarts"), SAVED = Work.counter("tileVertexDepthSaved");

    /** One of the game's two tile shaders and ours in its place. */
    static final class Prog {
        final int stock, near, far, blend, pixels;
        final TextureDraw start = new TextureDraw();
        final int own;

        Prog(int stock, int near, int pixels, int blend, int far, int own) {
            this.stock = stock; this.near = near; this.pixels = pixels; this.blend = blend; this.far = far; this.own = own;
            TextureDraw.StartShader(start, own);
        }
    }

    /** The program of a shader start, null when it is none of ours. Replaced in tests. */
    interface Programs { Prog of(int id); }
    static Programs programs = TileVertexDepth::resolve;

    /** Runs a draw the stock way. Replaced in tests. */
    interface Stock { void add(Object ring, TextureDraw draw, TextureDraw prev, Style style) throws Throwable; }
    static Stock stock = (ring, draw, prev, style) -> { Fields.ADD.invokeExact((SpriteRenderer.RingBuffer) ring, draw, prev, style); };   // a statement: as an expression the call would ask for a result

    private static final class Fields {
        static final VarHandle LOCATION = of("location", int.class), F1 = of("f1", float.class), NEXT = of("next", ShaderUniformSetter.class);
        static final MethodHandle ADD = Game.method(SpriteRenderer.RingBuffer.class, "add", MethodType.methodType(void.class, TextureDraw.class, TextureDraw.class, Style.class));
        private static VarHandle of(String name, Class<?> type) { return Game.field(ShaderUniformSetter.class, name, type); }
    }

    private static Prog open;                 // our shader is the bound one, in the order of the list
    private static float near, far;           // the current tile's depths
    private static TextureDraw lastStart;     // the current tile's start in the list, not run
    private static Style lastStyle;
    private static TextureDraw swallowed, beforeSwallowed;
    private static boolean quad, bypass;

    /** At the top of add: the draw to go on with (often the same one), null to leave it out. Public: the rewritten class calls it. */
    public static TextureDraw step(Object ring, TextureDraw draw, TextureDraw prev, Style style) {
        if (!guard.on || bypass) return draw;
        if (prev == null) { open = null; swallowed = null; }   // a new list
        if (style == null) return draw;   // the game leaves it out
        try {
            TextureDraw.Type type = draw.type;
            if (type == TextureDraw.Type.glDraw) { quad = open != null; return draw; }
            if (type == TextureDraw.Type.StartShader) {
                Prog p = draw.drawer instanceof ShaderUniformSetter u ? programs.of(draw.a) : null;
                if (p == null || !depths((ShaderUniformSetter) draw.drawer, p)) { open = null; return draw; }
                lastStart = draw; lastStyle = style;
                if (open == p) { SAVED.increment(); beforeSwallowed = before(prev); swallowed = draw; return null; }
                STARTS.increment();
                open = p;
                return p.start;
            }
            if (open == null || keepsShader(type)) return draw;
            open = null;
            bypass = true;
            try { stock.add(ring, lastStart, before(prev), lastStyle); }
            finally { bypass = false; }
            return draw;
        } catch (Throwable t) { open = null; quad = false; guard.fail(t); return draw; }
    }

    /** The draw before this one, a left-out start not counted: the game ends a batch after anything that is no quad. Public: see {@link #step}. */
    public static TextureDraw before(TextureDraw prev) { return prev != null && prev == swallowed ? beforeSwallowed : prev; }

    /** At the end of add: the four corners just written get the tile's depths. Public: see {@link #step}. */
    public static void written(FloatBuffer to) {
        if (!quad) return;
        quad = false;
        int at = to.position() - 4 * VERTEX_FLOATS + DEPTH_AT;
        for (int i = 0; i < 4; i++, at += VERTEX_FLOATS) { to.put(at, near); to.put(at + 1, far); }
    }

    /** In place of "is it the same picture": also true for two pictures on one sheet, while tiles run. Public: see {@link #step}. */
    public static boolean same(Texture a, Texture b) {
        return a == b || open != null && quad && a != null && b != null && a.getTextureId() != null && a.getTextureId() == b.getTextureId()
            && a.bindAlways == b.bindAlways && a.isReady() && b.isReady() && !a.isDestroyed() && !b.isDestroyed() && a.isValid() && b.isValid();
    }

    /** Reads the start's numbers; false when it is not exactly the tile start (near, a switch the shader ignores, near again, far). */
    private static boolean depths(ShaderUniformSetter u, Prog p) {
        ShaderUniformSetter pixels = next(u), blend = next(pixels), last = next(blend);
        if (last == null || next(last) != null || loc(u) != p.near || loc(pixels) != p.pixels || loc(blend) != p.blend || loc(last) != p.far) return false;
        float a = (float) Fields.F1.get(u);
        if (Float.floatToRawIntBits(a) != Float.floatToRawIntBits((float) Fields.F1.get(blend))) return false;
        near = a;
        far = (float) Fields.F1.get(last);
        return true;
    }

    private static ShaderUniformSetter next(ShaderUniformSetter u) { return u == null ? null : (ShaderUniformSetter) Fields.NEXT.get(u); }
    private static int loc(ShaderUniformSetter u) { return (int) Fields.LOCATION.get(u); }

    /** Operations that set one GL state and neither draw nor look at the shader. Everything else gets the game's own shader back first. */
    static boolean keepsShader(TextureDraw.Type t) {
        return switch (t) {
            case glStencilFunc, glAlphaFunc, glStencilOp, glEnable, glDisable, glColorMask, glStencilMask, glBlendFunc, glBlendEquation, glBlendFuncSeparate,
                 glDepthMask, glDepthFunc, glIgnoreStyles, BeginProfile, EndProfile -> true;
            default -> false;
        };
    }

    // ---- the programs, made at the first tile on the render thread ----

    private static Prog plain, opaque;
    private static int refused = -1, refusedToo = -1;   // stock programs that keep the game's way

    private static Prog resolve(int id) {
        if (plain != null && plain.stock == id) return plain;
        if (opaque != null && opaque.stock == id) return opaque;
        if (id == refused || id == refusedToo) return null;
        TileDepthShader a = SceneShaderStore.tileDepthShader, b = SceneShaderStore.opaqueDepthShader;
        if (a != null && a.getID() == id) {
            plain = make(a, "tileWithDepth", "pzbutter_tileDepth", "0ffec3fa1a65", "fcef0a1d905e");
            if (plain == null) refused = id;
            return plain;
        }
        if (b != null && b.getID() == id) {
            opaque = make(b, "opaqueWithDepth", "pzbutter_tileDepthOpaque", "0ffec3fa1a65", "d2981cf5f8b0");
            if (opaque == null) refusedToo = id;
            return opaque;
        }
        return null;
    }

    private static Prog make(Shader stock, String stockName, String ownName, String vert, String frag) {
        try {
            if (!vert.equals(hash(text(stockName + ".vert"))) || !frag.equals(hash(text(stockName + ".frag")))) {
                Log.say("tileVertexDepth: the shader " + stockName + " is not the game's own, its tiles are drawn the game's way");
                return null;
            }
            TileDepthShader own = new TileDepthShader(ownName);
            if (!own.isCompiled()) { Log.say("tileVertexDepth: the shader " + ownName + " did not compile, its tiles are drawn the game's way"); return null; }
            ShaderProgram p = stock.getProgram();
            Log.say("tileVertexDepth: " + stockName + " tiles share shader starts");
            return new Prog(stock.getID(), at(p, "zDepth", 5126), at(p, "drawPixels", 5124), at(p, "zDepthBlendZ", 5126), at(p, "zDepthBlendToZ", 5126), own.getID());
        } catch (Exception e) {
            Log.say("tileVertexDepth: " + stockName + ": " + e + "; its tiles are drawn the game's way");
            return null;
        }
    }

    /** Where the game's setter puts a value; -1 for one the driver dropped, as the game's setter has it. */
    private static int at(ShaderProgram p, String name, int type) {
        ShaderProgram.Uniform u = p.getUniform(name, type, false);
        return u == null ? -1 : u.loc;
    }

    private static String text(String name) throws java.io.IOException {
        try (var in = new java.io.BufferedReader(zombie.core.IndieFileLoader.getStreamReader("media/shaders/" + name))) { return in.readAllAsString(); }
    }

    /** The first 12 digits of the text's hash, blank lines and spaces at the line ends left out. */
    static String hash(String text) {
        String t = text.lines().map(String::strip).filter(s -> !s.isEmpty()).collect(java.util.stream.Collectors.joining("\n"));
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(t.getBytes(java.nio.charset.StandardCharsets.UTF_8))).substring(0, 12);
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /** The rewrite, in a class of its own: the fields above load TextureDraw, and a class that loads while another is rewritten never gets its own rewrites. */
    static final class Weave {
        private static final ClassDesc SELF = ClassDesc.of("pzbutter.TileVertexDepth"), RING = ClassDesc.of("zombie.core.SpriteRenderer$RingBuffer");
        private static final String DRAW = "Lzombie/core/textures/TextureDraw;", STYLE = "Lzombie/core/Styles/Style;", TEX = "Lzombie/core/textures/Texture;";

        /** add: step and before at the top, written before each return. isStateChanged: the three picture comparisons ask same. */
        static byte[] rewrite(byte[] classFile, ClassLoader loader) {
            ClassModel m = Rewrites.parseAs(classFile, CLS);
            if (m == null) return Miss.because("TileVertexDepth.rewrite: not RingBuffer");
            int[] tops = {0}, tests = {0};
            byte[] one = Rewrites.apply(m, loader, x -> x.methodName().equalsString("add") && x.methodType().equalsString("(" + DRAW + DRAW + STYLE + ")V"), new CodeTransform() {
                @Override public void atStart(CodeBuilder cb) {
                    tops[0]++;
                    Label go = cb.newLabel();
                    cb.aload(0).aload(1).aload(2).aload(3).invokestatic(SELF, "step", MethodTypeDesc.ofDescriptor("(Ljava/lang/Object;" + DRAW + DRAW + STYLE + ")" + DRAW))
                      .dup().astore(1).ifnonnull(go).return_().labelBinding(go)
                      .aload(2).invokestatic(SELF, "before", MethodTypeDesc.ofDescriptor("(" + DRAW + ")" + DRAW)).astore(2);
                }
                @Override public void accept(CodeBuilder cb, CodeElement e) {
                    if (e instanceof ReturnInstruction)
                        cb.aload(0).getfield(RING, "currentVertices", ClassDesc.of("java.nio.FloatBuffer")).invokestatic(SELF, "written", MethodTypeDesc.ofDescriptor("(Ljava/nio/FloatBuffer;)V"));
                    cb.with(e);
                }
            });
            boolean[] picture = {false};
            byte[] two = Rewrites.apply(Rewrites.parseAs(one, CLS), loader, x -> x.methodName().equalsString("isStateChanged"), (cb, e) -> {
                if (picture[0] && e instanceof BranchInstruction b && b.opcode() == Opcode.IF_ACMPEQ) {
                    tests[0]++;
                    cb.invokestatic(SELF, "same", MethodTypeDesc.ofDescriptor("(" + TEX + TEX + ")Z")).ifne(b.target());
                } else cb.with(e);
                if (e instanceof java.lang.classfile.Instruction) picture[0] = e instanceof FieldInstruction f && f.opcode() == Opcode.GETFIELD && f.type().equalsString(TEX);
            });
            return tops[0] == 1 && tests[0] == 3 ? two : Miss.because("TileVertexDepth.rewrite: expected 1 add and 3 picture tests, found " + tops[0] + " and " + tests[0]);
        }
    }
}
