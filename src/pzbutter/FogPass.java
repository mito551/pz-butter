package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * G3 fogPass: ImprovedFogDrawer draws each fog rectangle as its own full-screen-shaded quad with its own uniform updates. Here the frame's rectangles
 * go into one vertex buffer (the values that change from one rectangle to the next are vertex attributes), are drawn once into a buffer of
 * fogScalePct percent per axis that is depth-tested against a copy of the scene depth (reduced per block to its nearest value below 100 percent), and
 * the buffer is laid over the scene once (premultiplied, depth-aware at edges). Over a buffer that starts clear, sequential source-over blending of the
 * rectangles and then one premultiplied composite give the same colour as blending each rectangle onto the scene. A shader, framebuffer or blit failure
 * puts the stock drawer back for the session.
 */
public final class FogPass {
    private FogPass() {}

    static volatile boolean on;
    static int scalePct = 25;
    private static volatile boolean broken;
    static boolean depthInPlace;

    static void init() {
        on = Settings.flag("fogPass");
        depthInPlace = Settings.flag("fogDepthInPlace");
        scalePct = clampScale(Settings.num("fogScalePct", 25, 25, 100));
    }

    // ---- pure ----

    static int clampScale(int pct) { return Math.max(25, Math.min(100, pct)); }

    /** A buffer side: the viewport side at pct percent, at least one texel. */
    static int scaled(int full, int pct) { return Math.max(1, Math.round(full * clampScale(pct) / 100.0f)); }

    static final int RECORD_BYTES = 60;
    static final int VERTEX_FLOATS = 9;

    /**
     * Rectangle number i of the drawer's buffer as four vertices: position (2), depth (1), rectangleInfo (4: the corner and size truncated to whole
     * numbers, as the stock sets it), and the two per-rectangle values the stock puts in screenInfo.w and cameraInfo.w (2). Vertex order is the stock's:
     * (x0,y0), (x1,y0), (x1,y1), (x0,y1) with the depths d0..d3.
     */
    static void pack(ByteBuffer rb, int i, float[] out, int at) {
        int b = i * RECORD_BYTES;
        float x0 = rb.getFloat(b), y0 = rb.getFloat(b + 4), x1 = rb.getFloat(b + 8), y1 = rb.getFloat(b + 12);
        float d0 = rb.getFloat(b + 32), d1 = rb.getFloat(b + 36), d2 = rb.getFloat(b + 40), d3 = rb.getFloat(b + 44);
        float cameraW = rb.getFloat(b + 48), layerAlpha = rb.getFloat(b + 52);
        float rx = (float) (int) x0, ry = (float) (int) y0, rw = (float) (int) (x1 - x0), rh = (float) (int) (y1 - y0);
        float[] xs = {x0, x1, x1, x0}, ys = {y0, y0, y1, y1}, ds = {d0, d1, d2, d3};
        for (int v = 0; v < 4; v++, at += VERTEX_FLOATS) {
            out[at] = xs[v]; out[at + 1] = ys[v]; out[at + 2] = ds[v];
            out[at + 3] = rx; out[at + 4] = ry; out[at + 5] = rw; out[at + 6] = rh;
            out[at + 7] = layerAlpha; out[at + 8] = cameraW;
        }
    }

    static boolean latched() { return broken; }

    /**
     * fogDepthInPlace: why the scene's own depth texture cannot be used, or null. The fog buffer's pixels start at 0,0, so the viewport must too;
     * both scene attachments must be textures (the merge goes through a framebuffer that holds the color texture only, so that the merge never
     * reads a texture attached to the framebuffer it draws into); and the depth texture must read as plain values.
     */
    static String inPlaceRefusal(int vpX, int vpY, int depthType, int colorType, int compareMode) {
        final int texture = 0x1702;   // GL_TEXTURE
        if (vpX != 0 || vpY != 0) return "the viewport does not start at 0,0";
        if (depthType != texture) return "the scene depth is not a texture";
        if (colorType != texture) return "the scene color is not a texture";
        if (compareMode != 0) return "the scene depth is a comparison texture";
        return null;
    }

    static void fail(String why) {
        if (!broken) Log.say("fog pass: stock drawer for the rest of the session (" + why + ")");
        broken = true;
    }

    // ---- the drawer's fields ----

    private static VarHandle F_BUF, F_SCREEN1, F_SCREEN2, F_SCREEN3, F_TEX1, F_TEX2, F_TEX3, F_TEX4, F_WORLD1, F_WORLD2, F_WORLD3, F_WORLD4,
        F_SCALE1, F_SCALE2, F_COLOR1, F_COLOR2, F_COLOR3, F_PARAM1, F_PARAM2, F_PARAM3, F_PARAM4, F_CAM1, F_CAM2, F_CAM3;
    private static boolean bound, boundOk;

    private static VarHandle h(MethodHandles.Lookup lk, Class<?> c, String n, Class<?> t) throws ReflectiveOperationException { return lk.findVarHandle(c, n, t); }

    private static boolean bind() {
        if (bound) return boundOk;
        bound = true;
        try {
            var c = zombie.iso.weather.fog.ImprovedFogDrawer.class;
            var lk = MethodHandles.privateLookupIn(c, MethodHandles.lookup());
            F_BUF = h(lk, c, "rectangleBuffer", ByteBuffer.class);
            Class<?> f = float.class;
            F_SCREEN1 = h(lk, c, "screenInfo1", f); F_SCREEN2 = h(lk, c, "screenInfo2", f); F_SCREEN3 = h(lk, c, "screenInfo3", f);
            F_TEX1 = h(lk, c, "textureInfo1", f); F_TEX2 = h(lk, c, "textureInfo2", f); F_TEX3 = h(lk, c, "textureInfo3", f); F_TEX4 = h(lk, c, "textureInfo4", f);
            F_WORLD1 = h(lk, c, "worldOffset1", f); F_WORLD2 = h(lk, c, "worldOffset2", f); F_WORLD3 = h(lk, c, "worldOffset3", f); F_WORLD4 = h(lk, c, "worldOffset4", f);
            F_SCALE1 = h(lk, c, "scalingInfo1", f); F_SCALE2 = h(lk, c, "scalingInfo2", f);
            F_COLOR1 = h(lk, c, "colorInfo1", f); F_COLOR2 = h(lk, c, "colorInfo2", f); F_COLOR3 = h(lk, c, "colorInfo3", f);
            F_PARAM1 = h(lk, c, "paramInfo1", f); F_PARAM2 = h(lk, c, "paramInfo2", f); F_PARAM3 = h(lk, c, "paramInfo3", f); F_PARAM4 = h(lk, c, "paramInfo4", f);
            F_CAM1 = h(lk, c, "cameraInfo1", f); F_CAM2 = h(lk, c, "cameraInfo2", f); F_CAM3 = h(lk, c, "cameraInfo3", f);
            boundOk = true;
        } catch (Throwable t) {
            fail("drawer fields: " + t);
        }
        return boundOk;
    }

    // ---- hook (render thread) ----

    /** ImprovedFogDrawer.render, first thing: true when the frame's fog was drawn here, false when the stock drawer must run. */
    public static boolean render(zombie.iso.weather.fog.ImprovedFogDrawer d) {
        if (!on || broken) return false;
        try {
            if (!zombie.core.PerformanceSettings.fboRenderChunk || !bind()) return false;
            ByteBuffer rb = (ByteBuffer) F_BUF.get(d);
            if (rb.position() != 0 || rb.limit() < RECORD_BYTES) return false;
            var noise = zombie.iso.weather.fog.ImprovedFog.getNoiseTexture();
            if (noise == null || noise.getTextureId() == null) return false;
            return Gl.draw(d, rb, noise.getTextureId().getID());
        } catch (Throwable t) {
            fail(t.toString());
            Gl.cleanState();
            return false;
        }
    }

    private static float f(VarHandle h, Object d) { return (float) h.get(d); }

    /** The render thread's side. */
    static final class Gl {
        private static int fogProg, reduceProg, compProg, fogFbo, copyFbo, reducedFbo, fogTex, copyTex, reducedTex, vbo, ebo;
        private static int fullW, fullH, fogW, fogH, depthInternal;
        private static boolean depthStencil;
        private static int sceneDepth, sceneColor, builtDepth, builtColor, mergeFbo;   // fogDepthInPlace: 0 = the copy
        private static boolean refusalSaid;
        private static int frames;
        private static float[] verts = new float[0];
        private static FloatBuffer vbuf;
        private static IntBuffer ibuf;

        static void cleanState() {
            try {
                org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, saveFbo);
            } catch (Throwable t) { /* nothing more to do */ }
        }

        private static int saveFbo;
        private static float[] savedClear = new float[4];
        private static boolean wasStencil;

        static boolean draw(zombie.iso.weather.fog.ImprovedFogDrawer d, ByteBuffer rb, int noiseId) {
            int[] vp = new int[4];
            org.lwjgl.opengl.GL11.glGetIntegerv(org.lwjgl.opengl.GL11.GL_VIEWPORT, vp);
            int w = vp[2], h = vp[3];
            if (w <= 0 || h <= 0) return false;
            int src = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            saveFbo = src;
            int srcRead = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER_BINDING);
            int pct = scalePct;
            int sw = scaled(w, pct), sh = scaled(h, pct);
            boolean reduce = sw != w || sh != h;
            int n = rb.limit() / RECORD_BYTES;
            if (n <= 0) return true;

            int prevProg = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM);
            int prevVao = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_VERTEX_ARRAY_BINDING);
            int prevArray = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER_BINDING);
            int prevActive = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL13.GL_ACTIVE_TEXTURE);
            int[] prevTex = new int[3];
            for (int u = 0; u < 3; u++) { org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0 + u); prevTex[u] = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_TEXTURE_BINDING_2D); }
            boolean wasBlend = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_BLEND), wasDepth = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
            boolean wasMask = org.lwjgl.opengl.GL11.glGetBoolean(org.lwjgl.opengl.GL11.GL_DEPTH_WRITEMASK);
            int wasFunc = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_DEPTH_FUNC);
            boolean wasScissor = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST);

            savedClear = new float[4];
            org.lwjgl.opengl.GL11.glGetFloatv(org.lwjgl.opengl.GL11.GL_COLOR_CLEAR_VALUE, savedClear);
            wasStencil = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_STENCIL_TEST);
            try {
                org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
                chooseDepth(src, vp[0], vp[1]);
                if (!ensure(src, w, h, sw, sh, reduce)) { fail("buffers"); restore(src, srcRead, vp, prevProg, prevVao, prevArray, prevActive, prevTex, wasBlend, wasDepth, wasMask, wasFunc, wasScissor); return false; }
                org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST);
                org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_STENCIL_TEST);
                org.lwjgl.opengl.GL30.glBindVertexArray(vaoId());

                if (sceneDepth == 0) {
                    // the scene depth, copied
                    org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER, src);
                    org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER, copyFbo);
                    org.lwjgl.opengl.GL11.glGetError();
                    org.lwjgl.opengl.GL30.glBlitFramebuffer(vp[0], vp[1], vp[0] + w, vp[1] + h, 0, 0, w, h, org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, org.lwjgl.opengl.GL11.GL_NEAREST);
                    if (frames < 10 && org.lwjgl.opengl.GL11.glGetError() != 0) { fail("depth blit refused"); restore(src, srcRead, vp, prevProg, prevVao, prevArray, prevActive, prevTex, wasBlend, wasDepth, wasMask, wasFunc, wasScissor); return false; }
                }
                int depthSource = sceneDepth != 0 ? sceneDepth : copyTex;
                if (frames < 10) frames++;

                if (reduce) {
                    org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, reducedFbo);
                    org.lwjgl.opengl.GL11.glViewport(0, 0, sw, sh);
                    org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
                    org.lwjgl.opengl.GL11.glDepthFunc(519);
                    org.lwjgl.opengl.GL11.glDepthMask(true);
                    org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_BLEND);
                    use(reduceProg);
                    org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
                    org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, depthSource);
                    org.lwjgl.opengl.GL20.glUniform1i(loc(reduceProg, "uDepth"), 0);
                    org.lwjgl.opengl.GL20.glUniform2f(loc(reduceProg, "uInvScale"), (float) w / sw, (float) h / sh);
                    org.lwjgl.opengl.GL20.glUniform2i(loc(reduceProg, "uFullSize"), w, h);
                    org.lwjgl.opengl.GL11.glDrawArrays(org.lwjgl.opengl.GL11.GL_TRIANGLES, 0, 3);
                }

                // the rectangles, once
                int vertexFloats = VERTEX_FLOATS;
                if (verts.length < n * 4 * vertexFloats) verts = new float[n * 4 * vertexFloats * 2];
                for (int i = 0; i < n; i++) pack(rb, i, verts, i * 4 * vertexFloats);
                upload(n);
                org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, fogFbo);
                org.lwjgl.opengl.GL11.glViewport(0, 0, sw, sh);
                org.lwjgl.opengl.GL11.glClearColor(0f, 0f, 0f, 0f);
                org.lwjgl.opengl.GL11.glClear(org.lwjgl.opengl.GL11.GL_COLOR_BUFFER_BIT);
                org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
                org.lwjgl.opengl.GL11.glDepthFunc(513);
                org.lwjgl.opengl.GL11.glDepthMask(false);
                org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_BLEND);
                org.lwjgl.opengl.GL14.glBlendFuncSeparate(770, 771, 1, 771);
                use(fogProg);
                var mvp = zombie.core.Core.getInstance().projectionMatrixStack.peek().mul(zombie.core.Core.getInstance().modelViewMatrixStack.peek(), new org.joml.Matrix4f());
                var m = org.lwjgl.BufferUtils.createFloatBuffer(16);
                mvp.get(m);
                org.lwjgl.opengl.GL20.glUniformMatrix4fv(loc(fogProg, "ModelViewProjection"), false, m);
                org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
                org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, noiseId);
                org.lwjgl.opengl.GL20.glUniform1i(loc(fogProg, "NoiseTexture"), 0);
                org.lwjgl.opengl.GL20.glUniform4f(loc(fogProg, "screenInfo"), f(F_SCREEN1, d), f(F_SCREEN2, d), f(F_SCREEN3, d), 0f);
                org.lwjgl.opengl.GL20.glUniform4f(loc(fogProg, "textureInfo"), f(F_TEX1, d), f(F_TEX2, d), f(F_TEX3, d), f(F_TEX4, d));
                org.lwjgl.opengl.GL20.glUniform4f(loc(fogProg, "scalingInfo"), f(F_SCALE1, d), f(F_SCALE2, d), 0f, 0f);
                org.lwjgl.opengl.GL20.glUniform4f(loc(fogProg, "colorInfo"), f(F_COLOR1, d), f(F_COLOR2, d), f(F_COLOR3, d), 0f);
                org.lwjgl.opengl.GL20.glUniform4f(loc(fogProg, "worldOffset"), f(F_WORLD1, d), f(F_WORLD2, d), f(F_WORLD3, d), f(F_WORLD4, d));
                org.lwjgl.opengl.GL20.glUniform4f(loc(fogProg, "paramInfo"), f(F_PARAM1, d), f(F_PARAM2, d), f(F_PARAM3, d), f(F_PARAM4, d));
                org.lwjgl.opengl.GL20.glUniform4f(loc(fogProg, "cameraInfo"), f(F_CAM1, d), f(F_CAM2, d), f(F_CAM3, d), 0f);
                org.lwjgl.opengl.GL20.glUniform2f(loc(fogProg, "uInvScale"), (float) w / sw, (float) h / sh);
                org.lwjgl.opengl.GL20.glUniform2f(loc(fogProg, "uOrigin"), (float) vp[0], (float) vp[1]);
                org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, vbo);
                int stride = vertexFloats * 4;
                org.lwjgl.opengl.GL20.glEnableVertexAttribArray(0);
                org.lwjgl.opengl.GL20.glEnableVertexAttribArray(1);
                org.lwjgl.opengl.GL20.glEnableVertexAttribArray(2);
                org.lwjgl.opengl.GL20.glEnableVertexAttribArray(3);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(0, 2, 5126, false, stride, 0L);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(1, 1, 5126, false, stride, 8L);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(2, 4, 5126, false, stride, 12L);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(3, 2, 5126, false, stride, 28L);
                org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
                org.lwjgl.opengl.GL11.glDrawElements(4, n * 6, 5125, 0L);
                org.lwjgl.opengl.GL20.glDisableVertexAttribArray(0);
                org.lwjgl.opengl.GL20.glDisableVertexAttribArray(1);
                org.lwjgl.opengl.GL20.glDisableVertexAttribArray(2);
                org.lwjgl.opengl.GL20.glDisableVertexAttribArray(3);

                // the buffer over the scene, once
                org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, sceneDepth != 0 ? mergeFbo : src);
                org.lwjgl.opengl.GL11.glViewport(vp[0], vp[1], w, h);
                org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
                org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_BLEND);
                org.lwjgl.opengl.GL11.glBlendFunc(1, 771);
                use(compProg);
                org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
                org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, fogTex);
                org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE1);
                org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, depthSource);
                org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE2);
                org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, reduce ? reducedTex : depthSource);
                org.lwjgl.opengl.GL20.glUniform1i(loc(compProg, "uFog"), 0);
                org.lwjgl.opengl.GL20.glUniform1i(loc(compProg, "uSceneDepth"), 1);
                org.lwjgl.opengl.GL20.glUniform1i(loc(compProg, "uReduced"), 2);
                org.lwjgl.opengl.GL20.glUniform2i(loc(compProg, "uFullSize"), w, h);
                org.lwjgl.opengl.GL20.glUniform2i(loc(compProg, "uOrigin"), vp[0], vp[1]);
                org.lwjgl.opengl.GL20.glUniform2i(loc(compProg, "uFogSize"), sw, sh);
                org.lwjgl.opengl.GL20.glUniform1i(loc(compProg, "uReduce"), reduce ? 1 : 0);
                org.lwjgl.opengl.GL11.glDrawArrays(org.lwjgl.opengl.GL11.GL_TRIANGLES, 0, 3);
                if (frames < 10 && org.lwjgl.opengl.GL11.glGetError() != 0) { fail("GL error in the pass"); }   // latched; this frame's fog is already composited, so the stock drawer must not draw it again
            } catch (Throwable t) {
                fail(t.toString());
                restore(src, srcRead, vp, prevProg, prevVao, prevArray, prevActive, prevTex, wasBlend, wasDepth, wasMask, wasFunc, wasScissor);
                return false;
            }
            restore(src, srcRead, vp, prevProg, prevVao, prevArray, prevActive, prevTex, wasBlend, wasDepth, wasMask, wasFunc, wasScissor);
            zombie.core.opengl.GLStateRenderThread.restore();
            return true;
        }

        private static void restore(int src, int srcRead, int[] vp, int prog, int vao, int array, int active, int[] tex, boolean blend, boolean depth, boolean mask, int func, boolean scissor) {
            org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_DRAW_FRAMEBUFFER, src);
            org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER, srcRead);
            org.lwjgl.opengl.GL11.glViewport(vp[0], vp[1], vp[2], vp[3]);
            for (int u = 0; u < 3; u++) { org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0 + u); org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, tex[u]); }
            org.lwjgl.opengl.GL13.glActiveTexture(active);
            org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, array);
            org.lwjgl.opengl.GL30.glBindVertexArray(vao);
            zombie.core.ShaderHelper.glUseProgramObjectARB(prog);
            if (blend) org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_BLEND); else org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_BLEND);
            if (depth) org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_DEPTH_TEST); else org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
            if (scissor) org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST);
            if (wasStencil) org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_STENCIL_TEST);
            org.lwjgl.opengl.GL11.glClearColor(savedClear[0], savedClear[1], savedClear[2], savedClear[3]);
            org.lwjgl.opengl.GL11.glDepthMask(mask);
            org.lwjgl.opengl.GL11.glDepthFunc(func);
        }

        private static int vao;
        private static int vaoId() {
            if (vao == 0) vao = org.lwjgl.opengl.GL30.glGenVertexArrays();
            return vao;
        }

        private static void use(int prog) { zombie.core.ShaderHelper.glUseProgramObjectARB(prog); }

        private static final java.util.HashMap<Long, Integer> LOCS = new java.util.HashMap<>();
        private static int loc(int prog, String name) {
            return LOCS.computeIfAbsent(((long) prog << 32) ^ name.hashCode(), k -> org.lwjgl.opengl.GL20.glGetUniformLocation(prog, name));
        }

        private static void upload(int n) {
            if (vbuf == null || vbuf.capacity() < n * 4 * VERTEX_FLOATS) {
                vbuf = org.lwjgl.BufferUtils.createFloatBuffer(Math.max(1024, n * 4 * VERTEX_FLOATS * 2));
                int rects = vbuf.capacity() / (4 * VERTEX_FLOATS);
                ibuf = org.lwjgl.BufferUtils.createIntBuffer(rects * 6);
                for (int q = 0, v = 0; q < rects; q++, v += 4) ibuf.put(v).put(v + 1).put(v + 2).put(v).put(v + 2).put(v + 3);
                ibuf.flip();
                if (ebo == 0) ebo = org.lwjgl.opengl.GL15.glGenBuffers();
                org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
                org.lwjgl.opengl.GL15.glBufferData(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER, ibuf, org.lwjgl.opengl.GL15.GL_STATIC_DRAW);
            }
            if (vbo == 0) vbo = org.lwjgl.opengl.GL15.glGenBuffers();
            vbuf.clear();
            vbuf.put(verts, 0, n * 4 * VERTEX_FLOATS).flip();
            org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, vbo);
            org.lwjgl.opengl.GL15.glBufferData(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, vbuf, org.lwjgl.opengl.GL15.GL_STREAM_DRAW);
        }

        // ---- resources ----

        /** Programs once; textures and framebuffers for the viewport and buffer sizes (again when they change). False: something could not be made. */
        private static boolean ensure(int src, int w, int h, int sw, int sh, boolean reduce) {
            if (fogProg == 0) {
                fogProg = program(FogShaders.FOG_VERT, FogShaders.FOG_FRAG);
                reduceProg = program(FogShaders.FULL_VERT, FogShaders.REDUCE_FRAG);
                compProg = program(FogShaders.FULL_VERT, FogShaders.COMPOSITE_FRAG);
                if (fogProg == 0 || reduceProg == 0 || compProg == 0) return false;
            }
            if (w == fullW && h == fullH && sw == fogW && sh == fogH && fogFbo != 0 && builtDepth == sceneDepth && builtColor == sceneColor
                    && (reducedFbo != 0 || !reduce)) return true;
            if (!queryDepthFormat(src)) return false;
            freeTargets();
            int type = depthStencil ? (depthInternal == 36013 ? 36269 : 34042) : (depthInternal == 36012 ? 5126 : 5125);
            int format = depthStencil ? org.lwjgl.opengl.GL30.GL_DEPTH_STENCIL : org.lwjgl.opengl.GL11.GL_DEPTH_COMPONENT;
            int attach = depthStencil ? org.lwjgl.opengl.GL30.GL_DEPTH_STENCIL_ATTACHMENT : org.lwjgl.opengl.GL30.GL_DEPTH_ATTACHMENT;
            if (sceneDepth == 0) {
                copyTex = texture(depthInternal, w, h, format, type);
                copyFbo = org.lwjgl.opengl.GL30.glGenFramebuffers();
                org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, copyFbo);
                org.lwjgl.opengl.GL30.glFramebufferTexture2D(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, attach, org.lwjgl.opengl.GL11.GL_TEXTURE_2D, copyTex, 0);
                org.lwjgl.opengl.GL11.glDrawBuffer(org.lwjgl.opengl.GL11.GL_NONE);
                org.lwjgl.opengl.GL11.glReadBuffer(org.lwjgl.opengl.GL11.GL_NONE);
                if (org.lwjgl.opengl.GL30.glCheckFramebufferStatus(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER) != org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_COMPLETE) return false;
            } else {
                mergeFbo = org.lwjgl.opengl.GL30.glGenFramebuffers();
                org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, mergeFbo);
                org.lwjgl.opengl.GL30.glFramebufferTexture2D(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, org.lwjgl.opengl.GL30.GL_COLOR_ATTACHMENT0, org.lwjgl.opengl.GL11.GL_TEXTURE_2D, sceneColor, 0);
                if (org.lwjgl.opengl.GL30.glCheckFramebufferStatus(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER) != org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_COMPLETE) return false;
            }
            fogTex = texture(org.lwjgl.opengl.GL11.GL_RGBA8, sw, sh, org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER, org.lwjgl.opengl.GL11.GL_LINEAR);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL11.GL_TEXTURE_MAG_FILTER, org.lwjgl.opengl.GL11.GL_LINEAR);
            int fogDepth = sceneDepth != 0 ? sceneDepth : copyTex, fogAttach = attach;
            if (reduce) {
                reducedTex = texture(36012, sw, sh, org.lwjgl.opengl.GL11.GL_DEPTH_COMPONENT, 5126);
                reducedFbo = org.lwjgl.opengl.GL30.glGenFramebuffers();
                org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, reducedFbo);
                org.lwjgl.opengl.GL30.glFramebufferTexture2D(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, org.lwjgl.opengl.GL30.GL_DEPTH_ATTACHMENT, org.lwjgl.opengl.GL11.GL_TEXTURE_2D, reducedTex, 0);
                org.lwjgl.opengl.GL11.glDrawBuffer(org.lwjgl.opengl.GL11.GL_NONE);
                org.lwjgl.opengl.GL11.glReadBuffer(org.lwjgl.opengl.GL11.GL_NONE);
                if (org.lwjgl.opengl.GL30.glCheckFramebufferStatus(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER) != org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_COMPLETE) return false;
                fogDepth = reducedTex;
                fogAttach = org.lwjgl.opengl.GL30.GL_DEPTH_ATTACHMENT;
            }
            fogFbo = org.lwjgl.opengl.GL30.glGenFramebuffers();
            org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, fogFbo);
            org.lwjgl.opengl.GL30.glFramebufferTexture2D(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, org.lwjgl.opengl.GL30.GL_COLOR_ATTACHMENT0, org.lwjgl.opengl.GL11.GL_TEXTURE_2D, fogTex, 0);
            org.lwjgl.opengl.GL30.glFramebufferTexture2D(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, fogAttach, org.lwjgl.opengl.GL11.GL_TEXTURE_2D, fogDepth, 0);
            boolean ok = org.lwjgl.opengl.GL30.glCheckFramebufferStatus(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER) == org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_COMPLETE;
            org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, src);
            if (!ok) return false;
            fullW = w; fullH = h; fogW = sw; fogH = sh;
            builtDepth = sceneDepth; builtColor = sceneColor;
            return true;
        }

        /** fogDepthInPlace: the scene's own depth and color textures for this draw, or 0 for the copy (said once why). */
        private static void chooseDepth(int src, int vpX, int vpY) {
            sceneDepth = sceneColor = 0;
            if (!depthInPlace) return;
            org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER, src);
            int depthType = attachment(org.lwjgl.opengl.GL30.GL_DEPTH_ATTACHMENT, org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
            int colorType = attachment(org.lwjgl.opengl.GL30.GL_COLOR_ATTACHMENT0, org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
            int depth = 0, compare = 0;
            if (depthType == org.lwjgl.opengl.GL11.GL_TEXTURE) {
                depth = attachment(org.lwjgl.opengl.GL30.GL_DEPTH_ATTACHMENT, org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
                int prev = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_TEXTURE_BINDING_2D);
                org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, depth);
                compare = org.lwjgl.opengl.GL11.glGetTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL14.GL_TEXTURE_COMPARE_MODE);
                org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, prev);
            }
            String no = inPlaceRefusal(vpX, vpY, depthType, colorType, compare);
            if (no == null) {
                sceneDepth = depth;
                sceneColor = attachment(org.lwjgl.opengl.GL30.GL_COLOR_ATTACHMENT0, org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
            } else if (!refusalSaid) {
                refusalSaid = true;
                Log.say("fogDepthInPlace: the depth is copied: " + no);
            }
        }

        private static int attachment(int point, int what) {
            return org.lwjgl.opengl.GL30.glGetFramebufferAttachmentParameteri(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER, point, what);
        }

        /** The scene framebuffer's depth attachment: its internal format, so the copy can be a blit between equal formats. */
        private static boolean queryDepthFormat(int src) {
            org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER, src);
            int type = org.lwjgl.opengl.GL30.glGetFramebufferAttachmentParameteri(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER, org.lwjgl.opengl.GL30.GL_DEPTH_ATTACHMENT, org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
            int name = org.lwjgl.opengl.GL30.glGetFramebufferAttachmentParameteri(org.lwjgl.opengl.GL30.GL_READ_FRAMEBUFFER, org.lwjgl.opengl.GL30.GL_DEPTH_ATTACHMENT, org.lwjgl.opengl.GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
            int internal;
            if (type == org.lwjgl.opengl.GL30.GL_RENDERBUFFER) {
                int prev = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_RENDERBUFFER_BINDING);
                org.lwjgl.opengl.GL30.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, name);
                internal = org.lwjgl.opengl.GL30.glGetRenderbufferParameteri(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, org.lwjgl.opengl.GL30.GL_RENDERBUFFER_INTERNAL_FORMAT);
                org.lwjgl.opengl.GL30.glBindRenderbuffer(org.lwjgl.opengl.GL30.GL_RENDERBUFFER, prev);
            } else if (type == org.lwjgl.opengl.GL11.GL_TEXTURE) {
                int prev = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_TEXTURE_BINDING_2D);
                org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, name);
                internal = org.lwjgl.opengl.GL11.glGetTexLevelParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0, org.lwjgl.opengl.GL11.GL_TEXTURE_INTERNAL_FORMAT);
                org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, prev);
            } else {
                return false;
            }
            depthStencil = internal == org.lwjgl.opengl.GL30.GL_DEPTH24_STENCIL8 || internal == 36013;
            boolean plain = internal == 33189 || internal == 33190 || internal == 33191 || internal == 36012 || internal == 32854;
            depthInternal = internal == 32854 ? 33189 : internal;
            return depthStencil || plain;
        }

        private static int texture(int internal, int w, int h, int format, int type) {
            int t = org.lwjgl.opengl.GL11.glGenTextures();
            org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, t);
            org.lwjgl.opengl.GL11.glTexImage2D(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0, internal, w, h, 0, format, type, (java.nio.ByteBuffer) null);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER, org.lwjgl.opengl.GL11.GL_NEAREST);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL11.GL_TEXTURE_MAG_FILTER, org.lwjgl.opengl.GL11.GL_NEAREST);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL11.GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL11.GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
            return t;
        }

        private static void freeTargets() {
            for (int t : new int[] {fogTex, copyTex, reducedTex}) if (t != 0) org.lwjgl.opengl.GL11.glDeleteTextures(t);
            for (int f : new int[] {fogFbo, copyFbo, reducedFbo, mergeFbo}) if (f != 0) org.lwjgl.opengl.GL30.glDeleteFramebuffers(f);
            fogTex = copyTex = reducedTex = fogFbo = copyFbo = reducedFbo = mergeFbo = 0;
        }

        private static int program(String vert, String frag) {
            int v = shader(org.lwjgl.opengl.GL20.GL_VERTEX_SHADER, vert), f = shader(org.lwjgl.opengl.GL20.GL_FRAGMENT_SHADER, frag);
            if (v == 0 || f == 0) return 0;
            int p = org.lwjgl.opengl.GL20.glCreateProgram();
            org.lwjgl.opengl.GL20.glAttachShader(p, v);
            org.lwjgl.opengl.GL20.glAttachShader(p, f);
            org.lwjgl.opengl.GL20.glLinkProgram(p);
            org.lwjgl.opengl.GL20.glDeleteShader(v);
            org.lwjgl.opengl.GL20.glDeleteShader(f);
            if (org.lwjgl.opengl.GL20.glGetProgrami(p, org.lwjgl.opengl.GL20.GL_LINK_STATUS) == 0) {
                Log.say("fog pass: link failed: " + org.lwjgl.opengl.GL20.glGetProgramInfoLog(p, 2048));
                org.lwjgl.opengl.GL20.glDeleteProgram(p);
                return 0;
            }
            return p;
        }

        private static int shader(int kind, String src) {
            int s = org.lwjgl.opengl.GL20.glCreateShader(kind);
            org.lwjgl.opengl.GL20.glShaderSource(s, src);
            org.lwjgl.opengl.GL20.glCompileShader(s);
            if (org.lwjgl.opengl.GL20.glGetShaderi(s, org.lwjgl.opengl.GL20.GL_COMPILE_STATUS) == 0) {
                Log.say("fog pass: shader compile failed: " + org.lwjgl.opengl.GL20.glGetShaderInfoLog(s, 2048));
                org.lwjgl.opengl.GL20.glDeleteShader(s);
                return 0;
            }
            return s;
        }
    }
}
