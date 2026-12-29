package pzbutter;

import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

/**
 * rainTilesInstanced (Plan 33 C6, stage 2): the render thread packs the template cell once into its own vertex buffer and draws it once for
 * all visible cell origins (glDrawElementsInstanced, the origin from gl_InstanceID), instead of copying every particle into every cell and
 * pushing ~90k quads through VBORenderer. The shader is the game's PositionColorUV shader (modulate, discard under alpha 0.01) with the origin
 * added; matrices are the game's own stacks. The drawer's lists are emptied so the stock render draws nothing; the draw happens after it.
 * Render thread only. Any failure puts the grid back and the stage-1 copies run.
 */
final class RainInstanced {
    private RainInstanced() {}

    static final Guard guard = new Guard("rainTilesInstanced");
    static final int FLOATS = 8, VERT_BYTES = FLOATS * 4;   // x, y, u, v, r, g, b, a

    // ---- pure parts ----

    /** Writes the 4 vertices of the particle packed at pos (x1..y4, r, g, b, a) with the texture's uv rectangle; 32 floats, zero allocations. */
    static void quad(ByteBuffer b, int pos, float xs, float ys, float xe, float ye, float[] out, int o) {
        float r = b.getFloat(pos + 32), g = b.getFloat(pos + 36), bl = b.getFloat(pos + 40), a = b.getFloat(pos + 44);
        out[o]      = b.getFloat(pos);      out[o + 1]  = b.getFloat(pos + 4);  out[o + 2]  = xs; out[o + 3]  = ys; out[o + 4]  = r; out[o + 5]  = g; out[o + 6]  = bl; out[o + 7]  = a;
        out[o + 8]  = b.getFloat(pos + 8);  out[o + 9]  = b.getFloat(pos + 12); out[o + 10] = xe; out[o + 11] = ys; out[o + 12] = r; out[o + 13] = g; out[o + 14] = bl; out[o + 15] = a;
        out[o + 16] = b.getFloat(pos + 16); out[o + 17] = b.getFloat(pos + 20); out[o + 18] = xe; out[o + 19] = ye; out[o + 20] = r; out[o + 21] = g; out[o + 22] = bl; out[o + 23] = a;
        out[o + 24] = b.getFloat(pos + 24); out[o + 25] = b.getFloat(pos + 28); out[o + 26] = xs; out[o + 27] = ye; out[o + 28] = r; out[o + 29] = g; out[o + 30] = bl; out[o + 31] = a;
    }

    /** Packs one particle directly into the direct FloatBuffer (zero float[] intermediate copy, zero heap allocations). */
    static void quadToBuf(ByteBuffer b, int pos, float xs, float ys, float xe, float ye, FloatBuffer out, int o) {
        float r = b.getFloat(pos + 32), g = b.getFloat(pos + 36), bl = b.getFloat(pos + 40), a = b.getFloat(pos + 44);
        out.put(o,      b.getFloat(pos));      out.put(o + 1,  b.getFloat(pos + 4));  out.put(o + 2,  xs); out.put(o + 3,  ys); out.put(o + 4,  r); out.put(o + 5,  g); out.put(o + 6,  bl); out.put(o + 7,  a);
        out.put(o + 8,  b.getFloat(pos + 8));  out.put(o + 9,  b.getFloat(pos + 12)); out.put(o + 10, xe); out.put(o + 11, ys); out.put(o + 12, r); out.put(o + 13, g); out.put(o + 14, bl); out.put(o + 15, a);
        out.put(o + 16, b.getFloat(pos + 16)); out.put(o + 17, b.getFloat(pos + 20)); out.put(o + 18, xe); out.put(o + 19, ye); out.put(o + 20, r); out.put(o + 21, g); out.put(o + 22, bl); out.put(o + 23, a);
        out.put(o + 24, b.getFloat(pos + 24)); out.put(o + 25, b.getFloat(pos + 28)); out.put(o + 26, xs); out.put(o + 27, ye); out.put(o + 28, r); out.put(o + 29, g); out.put(o + 30, bl); out.put(o + 31, a);
    }

    /** The origin of instance id: the grid's cells run from index -1 to n-1 on each axis, as stage 1's expansion does. Writes {x, y}. */
    static void origin(int id, int nx, int startX, int startY, int w, int h, int[] out) {
        int cols = nx + 1;
        out[0] = startX + (id % cols - 1) * w;
        out[1] = startY + (id / cols - 1) * h;
    }

    static int instances(int nx, int ny) { return (nx + 1) * (ny + 1); }

    // ---- GL ----

    private static final String VERT = """
        #version 330
        layout (location = 0) in vec2 aPosition;
        layout (location = 1) in vec2 aUV1;
        layout (location = 2) in vec4 aColor;
        uniform mat4 ModelViewProjection;
        uniform ivec4 cell;   // columns, startX, startY, cell width
        uniform int cellH;
        out vec4 vColor;
        out vec2 vUV1;
        void main() {
            int ix = gl_InstanceID % cell.x - 1, iy = gl_InstanceID / cell.x - 1;
            vec2 o = vec2(float(cell.y + ix * cell.w), float(cell.z + iy * cellH));
            vColor = aColor;
            vUV1 = aUV1;
            gl_Position = ModelViewProjection * vec4(aPosition + o, 0.0, 1.0);
        }
        """;
    private static final String FRAG = """
        #version 330
        uniform sampler2D DIFFUSE;
        in vec4 vColor;
        in vec2 vUV1;
        out vec4 fragColor;
        void main() {
            vec4 texel = texture(DIFFUSE, vUV1);
            if (texel.a < 0.01) discard;
            fragColor = vColor * texel;
        }
        """;

    private static boolean tried;
    private static int prog, vao, vbo, ibo, locMvp, locCell, locCellH, locTex, idxQuads;
    private static final class H {
        static final VarHandle TEXTURES = Game.field(zombie.iso.weather.fx.WeatherParticleDrawer.class, "textures", ArrayList.class);
    }
    private static final float[] mvp = new float[16];
    private static final org.joml.Matrix4f tmpMv = new org.joml.Matrix4f(), tmpPr = new org.joml.Matrix4f();
    private static FloatBuffer vbuf;
    private static int pendingQuads;

    private record Batch(zombie.core.textures.Texture tex, int firstQuad, int quads) {}
    private static final ArrayList<Batch> batches = new ArrayList<>();
    private static Object pendingDrawer;
    private static RainTiles.Cells pendingCells;
    private static int drawn;
    private static boolean checked;

    static void init() {
        guard.arm();
        if (!guard.on) return;
        if (!RainTiles.guard.on) { guard.on = false; Log.say("rainTilesInstanced off: it needs rainTiles"); return; }
        if (H.TEXTURES == null) { guard.on = false; Log.say("rainTilesInstanced off: the drawer's texture list was not found"); }
    }

    private static int shader(int type, String src) {
        int s = GL20.glCreateShader(type);
        GL20.glShaderSource(s, src);
        GL20.glCompileShader(s);
        if (GL20.glGetShaderi(s, GL20.GL_COMPILE_STATUS) == 0) throw new IllegalStateException(GL20.glGetShaderInfoLog(s));
        return s;
    }

    private static void build() {
        int v = shader(GL20.GL_VERTEX_SHADER, VERT), f = shader(GL20.GL_FRAGMENT_SHADER, FRAG);
        prog = GL20.glCreateProgram();
        GL20.glAttachShader(prog, v);
        GL20.glAttachShader(prog, f);
        GL20.glLinkProgram(prog);
        GL20.glDeleteShader(v);
        GL20.glDeleteShader(f);
        if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == 0) throw new IllegalStateException(GL20.glGetProgramInfoLog(prog));
        locMvp = GL20.glGetUniformLocation(prog, "ModelViewProjection");
        locCell = GL20.glGetUniformLocation(prog, "cell");
        locCellH = GL20.glGetUniformLocation(prog, "cellH");
        locTex = GL20.glGetUniformLocation(prog, "DIFFUSE");
        vao = GL30.glGenVertexArrays();
        vbo = GL15.glGenBuffers();
        ibo = GL15.glGenBuffers();
        // Configure dedicated VAO layout once at init (instead of re-enabling/pointing 3 attribs + EBO every frame).
        int prevVao = GL11.glGetInteger(0x85B5), prevArr = GlShadow.readArrayBuffer();
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL20.glEnableVertexAttribArray(0);
        GL20.glEnableVertexAttribArray(1);
        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, VERT_BYTES, 0L);
        GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, VERT_BYTES, 8L);
        GL20.glVertexAttribPointer(2, 4, GL11.GL_FLOAT, false, VERT_BYTES, 16L);
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ibo);
        GL30.glBindVertexArray(prevVao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArr);
    }

    /**
     * WeatherParticleDrawer.render entry. True: the template is taken for the instanced draw (and the drawer's lists emptied); false: nothing
     * was taken, stage 1 expands its copies as before.
     */
    static boolean prepare(Object drawer, RainTiles.Cells c) {
        if (!guard.on || c == null) return false;
        try {
            if (!tried) { tried = true; build(); }
            ByteBuffer b = (ByteBuffer) RainTiles.drawerBuffer.get(drawer);
            var lists = (gnu.trove.list.array.TIntArrayList[]) RainTiles.drawerLists.get(drawer);
            @SuppressWarnings("unchecked") ArrayList<zombie.core.textures.Texture> texs = (ArrayList<zombie.core.textures.Texture>) H.TEXTURES.get(drawer);
            int total = 0;
            for (var l : lists) total += l.size();
            if (total == 0 || b.limit() == 0) return false;
            int need = total * 4 * FLOATS;
            if (vbuf == null || vbuf.capacity() < need) vbuf = BufferUtils.createFloatBuffer(Math.max(need, 2 * (vbuf == null ? 0 : vbuf.capacity())));
            batches.clear();
            int q = 0;
            for (int i = 0; i < lists.length && i < texs.size(); i++) {
                var l = lists[i];
                int n = l.size();
                if (n == 0) continue;
                var t = texs.get(i);
                float xs = t.getXStart(), ys = t.getYStart(), xe = t.getXEnd(), ye = t.getYEnd();
                for (int j = 0; j < n; j++) quadToBuf(b, l.getQuick(j), xs, ys, xe, ye, vbuf, (q + j) * 4 * FLOATS);
                batches.add(new Batch(t, q, n));
                q += n;
            }
            if (q != total) { batches.clear(); return false; }          // a list without a texture: stock draws it
            for (var l : lists) l.resetQuick();
            pendingQuads = q;
            pendingDrawer = drawer;
            pendingCells = c;
            return true;
        } catch (Throwable t) {
            batches.clear();
            pendingDrawer = null;
            guard.fail(t);
            if (!guard.on || tried && prog == 0) Log.say("rainTilesInstanced off: " + t);
            return false;
        }
    }

    /** WeatherParticleDrawer.render exit: the instanced draw of what prepare took. */
    static void draw(Object drawer) {
        if (pendingDrawer != drawer) return;
        pendingDrawer = null;
        RainTiles.Cells c = pendingCells;
        pendingCells = null;
        int prevProg = GlShadow.readProgram(), prevVao = GL11.glGetInteger(0x85B5), prevArr = GlShadow.readArrayBuffer(),
            prevActive = GlShadow.readActiveTexture(), prevTex0 = GlShadow.readTexture2d(0), lastTex = zombie.core.textures.Texture.lastTextureID;
        boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST), blend = GL11.glIsEnabled(GL11.GL_BLEND);
        try {
            int quads = pendingQuads;
            int need = quads * 4 * FLOATS;
            vbuf.position(0).limit(need);
            if (!checked) while (GL11.glGetError() != 0) {}   // drain pre-existing GL errors before frame-1 check
            GL30.glBindVertexArray(vao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, (long) need * 4L, GL15.GL_STREAM_DRAW);
            GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, vbuf);
            if (idxQuads < quads) {
                int cap = Math.max(quads, 2 * idxQuads);
                IntBuffer ix = BufferUtils.createIntBuffer(cap * 6);
                for (int k = 0; k < cap; k++) { int v = 4 * k; ix.put(v).put(v + 1).put(v + 2).put(v).put(v + 2).put(v + 3); }
                ix.flip();
                GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, ix, GL15.GL_STATIC_DRAW);
                idxQuads = cap;
            }
            GL20.glUseProgram(prog);
            matrices();
            GL20.glUniformMatrix4fv(locMvp, false, mvp);
            GL20.glUniform4i(locCell, c.nx() + 1, c.startX(), c.startY(), c.w());
            GL20.glUniform1i(locCellH, c.h());
            GL20.glUniform1i(locTex, 0);
            org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            int inst = instances(c.nx(), c.ny());
            for (int i = 0, m = batches.size(); i < m; i++) {
                Batch bt = batches.get(i);
                bt.tex.getTextureId().bind();
                GL31.glDrawElementsInstanced(GL11.GL_TRIANGLES, bt.quads * 6, GL11.GL_UNSIGNED_INT, (long) bt.firstQuad * 6 * 4, inst);
            }
            drawn += quads * inst;
            RainTiles.frames++;
            if (!checked) {
                checked = true;
                int err = GL11.glGetError();
                if (err != 0) { guard.on = false; Log.say("rainTilesInstanced off: GL error 0x" + Integer.toHexString(err) + " in the first draw"); }
            }
        } catch (Throwable t) {
            guard.fail(t);
        } finally {
            try {
                GL20.glUseProgram(prevProg);
                GL30.glBindVertexArray(prevVao);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArr);
                org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex0);
                if (prevActive != org.lwjgl.opengl.GL13.GL_TEXTURE0) org.lwjgl.opengl.GL13.glActiveTexture(prevActive);
                if (depth) GL11.glEnable(GL11.GL_DEPTH_TEST);
                if (!blend) GL11.glDisable(GL11.GL_BLEND);
                zombie.core.textures.Texture.lastTextureID = lastTex;
                zombie.core.ShaderHelper.forgetCurrentlyBound();
                zombie.core.opengl.GLStateRenderThread.restore();
            } catch (Throwable ignored) { }
            batches.clear();
        }
    }

    /** projection x modelView of the game's own stacks (an empty stack is the identity), column-major. */
    private static void matrices() {
        var core = zombie.core.Core.getInstance();
        if (core.modelViewMatrixStack.isEmpty()) tmpMv.identity(); else tmpMv.set(core.modelViewMatrixStack.peek());
        if (core.projectionMatrixStack.isEmpty()) tmpPr.identity(); else tmpPr.set(core.projectionMatrixStack.peek());
        tmpPr.mul(tmpMv).get(mvp);
    }

    static String status() { return "rainTilesInstanced: " + drawn + " quad instances drawn"; }

    static void reset() { tried = false; prog = vao = vbo = ibo = 0; idxQuads = 0; vbuf = null; checked = false; drawn = 0; pendingDrawer = null; batches.clear(); }
}
