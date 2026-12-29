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
        scalePct = clampScale(25);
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
     * (x0,y0), (x1,y0), (x1,y1), (x0,y1) with the depths d0..d3. Unrolled: zero float[4] allocations.
     */
    static void pack(ByteBuffer rb, int i, float[] out, int at) {
        int b = i * RECORD_BYTES;
        float x0 = rb.getFloat(b), y0 = rb.getFloat(b + 4), x1 = rb.getFloat(b + 8), y1 = rb.getFloat(b + 12);
        float d0 = rb.getFloat(b + 32), d1 = rb.getFloat(b + 36), d2 = rb.getFloat(b + 40), d3 = rb.getFloat(b + 44);
        float cameraW = rb.getFloat(b + 48), layerAlpha = rb.getFloat(b + 52);
        float rx = (float) (int) x0, ry = (float) (int) y0, rw = (float) (int) (x1 - x0), rh = (float) (int) (y1 - y0);
        out[at]      = x0; out[at + 1]  = y0; out[at + 2]  = d0; out[at + 3]  = rx; out[at + 4]  = ry; out[at + 5]  = rw; out[at + 6]  = rh; out[at + 7]  = layerAlpha; out[at + 8]  = cameraW;
        out[at + 9]  = x1; out[at + 10] = y0; out[at + 11] = d1; out[at + 12] = rx; out[at + 13] = ry; out[at + 14] = rw; out[at + 15] = rh; out[at + 16] = layerAlpha; out[at + 17] = cameraW;
        out[at + 18] = x1; out[at + 19] = y1; out[at + 20] = d2; out[at + 21] = rx; out[at + 22] = ry; out[at + 23] = rw; out[at + 24] = rh; out[at + 25] = layerAlpha; out[at + 26] = cameraW;
        out[at + 27] = x0; out[at + 28] = y1; out[at + 29] = d3; out[at + 30] = rx; out[at + 31] = ry; out[at + 32] = rw; out[at + 33] = rh; out[at + 34] = layerAlpha; out[at + 35] = cameraW;
    }

    /** Packs rectangle i directly into a direct FloatBuffer (zero intermediate float[] copy, zero allocations). */
    static void packToBuf(ByteBuffer rb, int i, FloatBuffer out, int at) {
        int b = i * RECORD_BYTES;
        float x0 = rb.getFloat(b), y0 = rb.getFloat(b + 4), x1 = rb.getFloat(b + 8), y1 = rb.getFloat(b + 12);
        float d0 = rb.getFloat(b + 32), d1 = rb.getFloat(b + 36), d2 = rb.getFloat(b + 40), d3 = rb.getFloat(b + 44);
        float cameraW = rb.getFloat(b + 48), layerAlpha = rb.getFloat(b + 52);
        float rx = (float) (int) x0, ry = (float) (int) y0, rw = (float) (int) (x1 - x0), rh = (float) (int) (y1 - y0);
        out.put(at,      x0); out.put(at + 1,  y0); out.put(at + 2,  d0); out.put(at + 3,  rx); out.put(at + 4,  ry); out.put(at + 5,  rw); out.put(at + 6,  rh); out.put(at + 7,  layerAlpha); out.put(at + 8,  cameraW);
        out.put(at + 9,  x1); out.put(at + 10, y0); out.put(at + 11, d1); out.put(at + 12, rx); out.put(at + 13, ry); out.put(at + 14, rw); out.put(at + 15, rh); out.put(at + 16, layerAlpha); out.put(at + 17, cameraW);
        out.put(at + 18, x1); out.put(at + 19, y1); out.put(at + 20, d2); out.put(at + 21, rx); out.put(at + 22, ry); out.put(at + 23, rw); out.put(at + 24, rh); out.put(at + 25, layerAlpha); out.put(at + 26, cameraW);
        out.put(at + 27, x0); out.put(at + 28, y1); out.put(at + 29, d3); out.put(at + 30, rx); out.put(at + 31, ry); out.put(at + 32, rw); out.put(at + 33, rh); out.put(at + 34, layerAlpha); out.put(at + 35, cameraW);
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

    // ---- the drawer's fields (static final VarHandles so C2 constant-folds all 24 loads) ----

    private static final class H {
        static final boolean OK;
        static final VarHandle BUF, SCREEN1, SCREEN2, SCREEN3, TEX1, TEX2, TEX3, TEX4, WORLD1, WORLD2, WORLD3, WORLD4,
            SCALE1, SCALE2, COLOR1, COLOR2, COLOR3, PARAM1, PARAM2, PARAM3, PARAM4, CAM1, CAM2, CAM3;
        static {
            VarHandle buf = null, s1 = null, s2 = null, s3 = null, t1 = null, t2 = null, t3 = null, t4 = null,
                w1 = null, w2 = null, w3 = null, w4 = null, sc1 = null, sc2 = null, c1 = null, c2 = null, c3 = null,
                p1 = null, p2 = null, p3 = null, p4 = null, cm1 = null, cm2 = null, cm3 = null;
            boolean ok = false;
            try {
                var c = zombie.iso.weather.fog.ImprovedFogDrawer.class;
                var lk = Game.lookup(c);
                buf = lk.findVarHandle(c, "rectangleBuffer", ByteBuffer.class);
                Class<?> f = float.class;
                s1 = lk.findVarHandle(c, "screenInfo1", f); s2 = lk.findVarHandle(c, "screenInfo2", f); s3 = lk.findVarHandle(c, "screenInfo3", f);
                t1 = lk.findVarHandle(c, "textureInfo1", f); t2 = lk.findVarHandle(c, "textureInfo2", f); t3 = lk.findVarHandle(c, "textureInfo3", f); t4 = lk.findVarHandle(c, "textureInfo4", f);
                w1 = lk.findVarHandle(c, "worldOffset1", f); w2 = lk.findVarHandle(c, "worldOffset2", f); w3 = lk.findVarHandle(c, "worldOffset3", f); w4 = lk.findVarHandle(c, "worldOffset4", f);
                sc1 = lk.findVarHandle(c, "scalingInfo1", f); sc2 = lk.findVarHandle(c, "scalingInfo2", f);
                c1 = lk.findVarHandle(c, "colorInfo1", f); c2 = lk.findVarHandle(c, "colorInfo2", f); c3 = lk.findVarHandle(c, "colorInfo3", f);
                p1 = lk.findVarHandle(c, "paramInfo1", f); p2 = lk.findVarHandle(c, "paramInfo2", f); p3 = lk.findVarHandle(c, "paramInfo3", f); p4 = lk.findVarHandle(c, "paramInfo4", f);
                cm1 = lk.findVarHandle(c, "cameraInfo1", f); cm2 = lk.findVarHandle(c, "cameraInfo2", f); cm3 = lk.findVarHandle(c, "cameraInfo3", f);
                ok = true;
            } catch (Throwable t) {
                fail("drawer fields: " + t);
            }
            BUF = buf; SCREEN1 = s1; SCREEN2 = s2; SCREEN3 = s3; TEX1 = t1; TEX2 = t2; TEX3 = t3; TEX4 = t4;
            WORLD1 = w1; WORLD2 = w2; WORLD3 = w3; WORLD4 = w4; SCALE1 = sc1; SCALE2 = sc2;
            COLOR1 = c1; COLOR2 = c2; COLOR3 = c3; PARAM1 = p1; PARAM2 = p2; PARAM3 = p3; PARAM4 = p4;
            CAM1 = cm1; CAM2 = cm2; CAM3 = cm3; OK = ok;
        }
    }

    // ---- hook (render thread) ----

    /** ImprovedFogDrawer.render, first thing: true when the frame's fog was drawn here, false when the stock drawer must run. */
    public static boolean render(zombie.iso.weather.fog.ImprovedFogDrawer d) {
        if (!on || broken) return false;
        try {
            if (!GameCompat.fboRenderChunk() || !H.OK) return false;
            ByteBuffer rb = (ByteBuffer) H.BUF.get(d);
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

    /** The render thread's side. */
    static final class Gl {
        private static int fogProg, reduceProg, compProg, fogFbo, copyFbo, reducedFbo, fogTex, copyTex, reducedTex, vbo, ebo;
        // Cached uniform locations resolved once at program link (zero HashMap/boxing/lambda per frame).
        private static int lRedDepth, lRedInvScale, lRedFullSize;
        private static int lFogMvp, lFogNoise, lFogScreen, lFogTex, lFogScale, lFogColor, lFogWorld, lFogParam, lFogCam, lFogInvScale, lFogOrigin;
        private static int lCmpFog, lCmpScene, lCmpRed, lCmpFull, lCmpOrigin, lCmpFogSize, lCmpReduce;
        private static int fullW, fullH, fogW, fogH, depthInternal;
        private static boolean depthStencil;
        private static int sceneDepth, sceneColor, builtDepth, builtColor, mergeFbo;   // fogDepthInPlace: 0 = the copy
        private static boolean refusalSaid;
        private static int frames;
        private static FloatBuffer vbuf;
        private static IntBuffer ibuf;
        private static boolean vaoConfigured;

        static void cleanState() {
            try {
                org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, saveFbo);
            } catch (Throwable t) { /* nothing more to do */ }
        }

        private static int saveFbo;
        private static float[] savedClear = new float[4];
        private static boolean wasStencil;

        private static final int[] vp = new int[4], prevTex = new int[3];   // render thread: refilled on every draw
        private static final org.joml.Matrix4f mvp = new org.joml.Matrix4f();
        private static final java.nio.FloatBuffer mvpBuf = org.lwjgl.BufferUtils.createFloatBuffer(16);

        static boolean draw(zombie.iso.weather.fog.ImprovedFogDrawer d, ByteBuffer rb, int noiseId) {
            GlShadow.readViewport(vp);
            int w = vp[2], h = vp[3];
            if (w <= 0 || h <= 0) return false;
            int src = GlShadow.readDrawFbo();
            saveFbo = src;
            int srcRead = GlShadow.readReadFbo();
            int pct = scalePct;
            int sw = scaled(w, pct), sh = scaled(h, pct);
            boolean reduce = sw != w || sh != h;
            int n = rb.limit() / RECORD_BYTES;
            if (n <= 0) return true;

            int prevProg = GlShadow.readProgram();
            int prevVao = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_VERTEX_ARRAY_BINDING);
            int prevArray = GlShadow.readArrayBuffer();
            int prevActive = GlShadow.readActiveTexture();
            for (int u = 0; u < 3; u++) prevTex[u] = GlShadow.readTexture2d(u);
            boolean wasBlend = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_BLEND), wasDepth = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
            boolean wasMask = org.lwjgl.opengl.GL11.glGetBoolean(org.lwjgl.opengl.GL11.GL_DEPTH_WRITEMASK);
            int wasFunc = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_DEPTH_FUNC);
            boolean wasScissor = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST);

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
                    if (frames < 10) org.lwjgl.opengl.GL11.glGetError();   // only drain error during warm-up frames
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
                    org.lwjgl.opengl.GL20.glUniform1i(lRedDepth, 0);
                    org.lwjgl.opengl.GL20.glUniform2f(lRedInvScale, (float) w / sw, (float) h / sh);
                    org.lwjgl.opengl.GL20.glUniform2i(lRedFullSize, w, h);
                    org.lwjgl.opengl.GL11.glDrawArrays(org.lwjgl.opengl.GL11.GL_TRIANGLES, 0, 3);
                }

                // the rectangles, packed straight into direct FloatBuffer (zero float[] intermediate copy)
                upload(rb, n);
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
                zombie.core.Core.getInstance().projectionMatrixStack.peek().mul(zombie.core.Core.getInstance().modelViewMatrixStack.peek(), mvp);
                mvp.get(mvpBuf);   // absolute: the buffer's position does not move
                org.lwjgl.opengl.GL20.glUniformMatrix4fv(lFogMvp, false, mvpBuf);
                org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
                org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, noiseId);
                org.lwjgl.opengl.GL20.glUniform1i(lFogNoise, 0);
                org.lwjgl.opengl.GL20.glUniform4f(lFogScreen, (float) H.SCREEN1.get(d), (float) H.SCREEN2.get(d), (float) H.SCREEN3.get(d), 0f);
                org.lwjgl.opengl.GL20.glUniform4f(lFogTex, (float) H.TEX1.get(d), (float) H.TEX2.get(d), (float) H.TEX3.get(d), (float) H.TEX4.get(d));
                org.lwjgl.opengl.GL20.glUniform4f(lFogScale, (float) H.SCALE1.get(d), (float) H.SCALE2.get(d), 0f, 0f);
                org.lwjgl.opengl.GL20.glUniform4f(lFogColor, (float) H.COLOR1.get(d), (float) H.COLOR2.get(d), (float) H.COLOR3.get(d), 0f);
                org.lwjgl.opengl.GL20.glUniform4f(lFogWorld, (float) H.WORLD1.get(d), (float) H.WORLD2.get(d), (float) H.WORLD3.get(d), (float) H.WORLD4.get(d));
                org.lwjgl.opengl.GL20.glUniform4f(lFogParam, (float) H.PARAM1.get(d), (float) H.PARAM2.get(d), (float) H.PARAM3.get(d), (float) H.PARAM4.get(d));
                org.lwjgl.opengl.GL20.glUniform4f(lFogCam, (float) H.CAM1.get(d), (float) H.CAM2.get(d), (float) H.CAM3.get(d), 0f);
                org.lwjgl.opengl.GL20.glUniform2f(lFogInvScale, (float) w / sw, (float) h / sh);
                org.lwjgl.opengl.GL20.glUniform2f(lFogOrigin, (float) vp[0], (float) vp[1]);
                org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL32.GL_DEPTH_CLAMP);   // a depth past the ends is held there, as the stock's gl_FragDepth is, not cut off
                org.lwjgl.opengl.GL11.glDrawElements(4, n * 6, 5125, 0L);
                org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL32.GL_DEPTH_CLAMP);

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
                org.lwjgl.opengl.GL20.glUniform1i(lCmpFog, 0);
                org.lwjgl.opengl.GL20.glUniform1i(lCmpScene, 1);
                org.lwjgl.opengl.GL20.glUniform1i(lCmpRed, 2);
                org.lwjgl.opengl.GL20.glUniform2i(lCmpFull, w, h);
                org.lwjgl.opengl.GL20.glUniform2i(lCmpOrigin, vp[0], vp[1]);
                org.lwjgl.opengl.GL20.glUniform2i(lCmpFogSize, sw, sh);
                org.lwjgl.opengl.GL20.glUniform1i(lCmpReduce, reduce ? 1 : 0);
                org.lwjgl.opengl.GL11.glDrawArrays(org.lwjgl.opengl.GL11.GL_TRIANGLES, 0, 3);
                if (frames < 10 && org.lwjgl.opengl.GL11.glGetError() != 0) { fail("GL error in the pass"); }   // latched; this frame's fog is already composited, so the stock drawer must not draw it again
            } catch (Throwable t) {
                fail(t.toString());
                restore(src, srcRead, vp, prevProg, prevVao, prevArray, prevActive, prevTex, wasBlend, wasDepth, wasMask, wasFunc, wasScissor);
                zombie.core.opengl.GLStateRenderThread.restore();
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

        private static void upload(ByteBuffer rb, int n) {
            int need = n * 4 * VERTEX_FLOATS;
            if (vbuf == null || vbuf.capacity() < need) {
                vbuf = org.lwjgl.BufferUtils.createFloatBuffer(Math.max(1024, need * 2));
                int rects = vbuf.capacity() / (4 * VERTEX_FLOATS);
                ibuf = org.lwjgl.BufferUtils.createIntBuffer(rects * 6);
                for (int q = 0, v = 0; q < rects; q++, v += 4) ibuf.put(v).put(v + 1).put(v + 2).put(v).put(v + 2).put(v + 3);
                ibuf.flip();
                if (ebo == 0) ebo = org.lwjgl.opengl.GL15.glGenBuffers();
                org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
                org.lwjgl.opengl.GL15.glBufferData(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER, ibuf, org.lwjgl.opengl.GL15.GL_STATIC_DRAW);
            }
            if (vbo == 0) vbo = org.lwjgl.opengl.GL15.glGenBuffers();
            vbuf.clear();   // the last frame left its size as the limit, and put(index, x) checks it
            for (int i = 0; i < n; i++) packToBuf(rb, i, vbuf, i * 4 * VERTEX_FLOATS);
            vbuf.position(0).limit(need);
            org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, vbo);
            if (!vaoConfigured) {
                int stride = VERTEX_FLOATS * 4;
                org.lwjgl.opengl.GL20.glEnableVertexAttribArray(0);
                org.lwjgl.opengl.GL20.glEnableVertexAttribArray(1);
                org.lwjgl.opengl.GL20.glEnableVertexAttribArray(2);
                org.lwjgl.opengl.GL20.glEnableVertexAttribArray(3);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(0, 2, 5126, false, stride, 0L);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(1, 1, 5126, false, stride, 8L);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(2, 4, 5126, false, stride, 12L);
                org.lwjgl.opengl.GL20.glVertexAttribPointer(3, 2, 5126, false, stride, 28L);
                org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
                vaoConfigured = true;
            }
            org.lwjgl.opengl.GL15.glBufferData(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, (long) vbuf.capacity() * 4L, org.lwjgl.opengl.GL15.GL_STREAM_DRAW);
            org.lwjgl.opengl.GL15.glBufferSubData(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, 0L, vbuf);
        }

        // ---- resources ----

        /** Programs once; textures and framebuffers for the viewport and buffer sizes (again when they change). False: something could not be made. */
        private static boolean ensure(int src, int w, int h, int sw, int sh, boolean reduce) {
            if (fogProg == 0) {
                fogProg = program(FogShaders.FOG_VERT, FogShaders.FOG_FRAG);
                reduceProg = program(FogShaders.FULL_VERT, FogShaders.REDUCE_FRAG);
                compProg = program(FogShaders.FULL_VERT, FogShaders.COMPOSITE_FRAG);
                if (fogProg == 0 || reduceProg == 0 || compProg == 0) return false;
                lRedDepth = org.lwjgl.opengl.GL20.glGetUniformLocation(reduceProg, "uDepth");
                lRedInvScale = org.lwjgl.opengl.GL20.glGetUniformLocation(reduceProg, "uInvScale");
                lRedFullSize = org.lwjgl.opengl.GL20.glGetUniformLocation(reduceProg, "uFullSize");
                lFogMvp = org.lwjgl.opengl.GL20.glGetUniformLocation(fogProg, "ModelViewProjection");
                lFogNoise = org.lwjgl.opengl.GL20.glGetUniformLocation(fogProg, "NoiseTexture");
                lFogScreen = org.lwjgl.opengl.GL20.glGetUniformLocation(fogProg, "screenInfo");
                lFogTex = org.lwjgl.opengl.GL20.glGetUniformLocation(fogProg, "textureInfo");
                lFogScale = org.lwjgl.opengl.GL20.glGetUniformLocation(fogProg, "scalingInfo");
                lFogColor = org.lwjgl.opengl.GL20.glGetUniformLocation(fogProg, "colorInfo");
                lFogWorld = org.lwjgl.opengl.GL20.glGetUniformLocation(fogProg, "worldOffset");
                lFogParam = org.lwjgl.opengl.GL20.glGetUniformLocation(fogProg, "paramInfo");
                lFogCam = org.lwjgl.opengl.GL20.glGetUniformLocation(fogProg, "cameraInfo");
                lFogInvScale = org.lwjgl.opengl.GL20.glGetUniformLocation(fogProg, "uInvScale");
                lFogOrigin = org.lwjgl.opengl.GL20.glGetUniformLocation(fogProg, "uOrigin");
                lCmpFog = org.lwjgl.opengl.GL20.glGetUniformLocation(compProg, "uFog");
                lCmpScene = org.lwjgl.opengl.GL20.glGetUniformLocation(compProg, "uSceneDepth");
                lCmpRed = org.lwjgl.opengl.GL20.glGetUniformLocation(compProg, "uReduced");
                lCmpFull = org.lwjgl.opengl.GL20.glGetUniformLocation(compProg, "uFullSize");
                lCmpOrigin = org.lwjgl.opengl.GL20.glGetUniformLocation(compProg, "uOrigin");
                lCmpFogSize = org.lwjgl.opengl.GL20.glGetUniformLocation(compProg, "uFogSize");
                lCmpReduce = org.lwjgl.opengl.GL20.glGetUniformLocation(compProg, "uReduce");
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
            GlShadow.invalidate();   // a deleted name may have been bound: its binding is gone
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
