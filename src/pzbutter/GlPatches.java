package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * Plan 24a: counting advice on the LWJGL GL entry points (count only: no call is skipped or changed). Each advice is one flag read and
 * array increments, no method call; strictMatch pins the one overload the game calls. Generated from tools/glsites.py output.
 */
@Uses({"glCounters"})
@On(Threads.Kind.ANY)
public final class GlPatches {
    private GlPatches() {}

    // ---- shadow shims: render thread only (the shadow is the context owner's state); each carries its own try ----

    public static void onActiveTexture(int unit) {
        try { GlCounts.C[GlCounts.ACTIVE_TEXTURE]++; if (Threads.render()) GlShadow.activeTexture(unit); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    public static void onBindTexture(int target, int id) {
        try { if (Threads.render()) GlShadow.texture(target, id); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    public static void onBindBuffer(int target, int id) {
        try { GlCounts.C[GlCounts.BUFFER_BIND]++; if (Threads.render()) GlShadow.buffer(target, id); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    public static void onBindFramebuffer(int target, int id) {
        try { GlCounts.C[GlCounts.FBO_BIND]++; if (Threads.render()) GlShadow.framebuffer(target, id); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    public static void onViewport(int x, int y, int w, int h) {
        try { GlCounts.C[GlCounts.VIEWPORT]++; if (Threads.render()) GlShadow.viewport(x, y, w, h); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    public static void onScissor(int x, int y, int w, int h) {
        try { GlCounts.C[GlCounts.SCISSOR]++; if (Threads.render()) GlShadow.scissor(x, y, w, h); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    public static void onDepthFunc(int func) {
        try { if (Threads.render()) GlShadow.depthFunc(func); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    public static void onDepthMask(boolean on) {
        try { if (Threads.render()) GlShadow.depthMask(on); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    public static void onBlendFunc(int s, int d) {
        try { if (Threads.render()) GlShadow.blendFunc(s, d); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    public static void onProgram(int id) {
        try { if (Threads.render()) GlShadow.program(id); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    public static void onUniformF(int loc, float a, float b, float c, float d, int n) {
        try { if (Threads.render()) GlShadow.uniform(loc, a, b, c, d, n); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    public static void onUniformI(int loc, int a, int b, int c, int d, int n) {
        try { if (Threads.render()) GlShadow.uniformI(loc, a, b, c, d, n); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    public static void onDeleteBuffer(int id) {
        try { GlBuffers.deleted(id); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    /** A program link or a context reset: every shadowed value is unknown until set again. Render thread. */
    public static void onInvalidate() {
        try { if (Threads.render()) GlShadow.invalidate(); } catch (Throwable t) { GlCounts.guard.fail(t); }
    }

    @Patch(className = "org.lwjgl.opengl.GL13", methodName = "glActiveTexture", strictMatch = true)
    public static class ActiveTexture {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0) {
            if (GlCounts.guard.on) GlPatches.onActiveTexture(a0);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glDrawArrays", strictMatch = true)
    public static class DrawArrays {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.DRAW_ARRAYS]++; GlCounts.C[GlCounts.VERTICES] += a2; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glDrawElements", strictMatch = true)
    public static class DrawElements {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2, @Patch.Argument(3) long a3) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.DRAW_ELEMENTS]++; GlCounts.C[GlCounts.VERTICES] += a1; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL12", methodName = "glDrawRangeElements", strictMatch = true)
    public static class DrawRangeElements {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2, @Patch.Argument(3) int a3, @Patch.Argument(4) int a4, @Patch.Argument(5) long a5) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.DRAW_ELEMENTS]++; GlCounts.C[GlCounts.VERTICES] += a3; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL31", methodName = "glDrawArraysInstanced", strictMatch = true)
    public static class DrawArraysInstanced {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2, @Patch.Argument(3) int a3) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.DRAW_OTHER]++; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL31", methodName = "glDrawElementsInstanced", strictMatch = true)
    public static class DrawElementsInstanced {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2, @Patch.Argument(3) long a3, @Patch.Argument(4) int a4) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.DRAW_OTHER]++; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform1i", strictMatch = true)
    public static class Uniform1i {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 1; GlPatches.onUniformI(a0, a1, 0, 0, 0, 1); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform1f", strictMatch = true)
    public static class Uniform1f {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) float a1) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 1; GlPatches.onUniformF(a0, a1, 0f, 0f, 0f, 1); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform2f", strictMatch = true)
    public static class Uniform2f {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) float a1, @Patch.Argument(2) float a2) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 2; GlPatches.onUniformF(a0, a1, a2, 0f, 0f, 2); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform3f", strictMatch = true)
    public static class Uniform3f {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) float a1, @Patch.Argument(2) float a2, @Patch.Argument(3) float a3) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 3; GlPatches.onUniformF(a0, a1, a2, a3, 0f, 3); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform4f", strictMatch = true)
    public static class Uniform4f {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) float a1, @Patch.Argument(2) float a2, @Patch.Argument(3) float a3, @Patch.Argument(4) float a4) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 4; GlPatches.onUniformF(a0, a1, a2, a3, a4, 4); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform2i", strictMatch = true)
    public static class Uniform2i {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 2; GlPatches.onUniformI(a0, a1, a2, 0, 0, 2); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform3i", strictMatch = true)
    public static class Uniform3i {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2, @Patch.Argument(3) int a3) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 3; GlPatches.onUniformI(a0, a1, a2, a3, 0, 3); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform4i", strictMatch = true)
    public static class Uniform4i {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2, @Patch.Argument(3) int a3, @Patch.Argument(4) int a4) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 4; GlPatches.onUniformI(a0, a1, a2, a3, a4, 4); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform2fv", strictMatch = true)
    public static class Uniform2fvBuf {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) java.nio.FloatBuffer a1) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += a1.remaining(); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform3fv", strictMatch = true)
    public static class Uniform3fvBuf {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) java.nio.FloatBuffer a1) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += a1.remaining(); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform4fv", strictMatch = true)
    public static class Uniform4fvBuf {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) java.nio.FloatBuffer a1) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += a1.remaining(); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform1fv", strictMatch = true)
    public static class Uniform1fvArr {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) float[] a1) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += a1.length; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform1iv", strictMatch = true)
    public static class Uniform1ivArr {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int[] a1) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += a1.length; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniformMatrix3fv", strictMatch = true)
    public static class UniformMatrix3fv {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) boolean a1, @Patch.Argument(2) java.nio.FloatBuffer a2) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += a2.remaining(); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniformMatrix4fv", strictMatch = true)
    public static class UniformMatrix4fv {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) boolean a1, @Patch.Argument(2) java.nio.FloatBuffer a2) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += a2.remaining(); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL15", methodName = "glBufferData", strictMatch = true)
    public static class BufferDataBytes {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) java.nio.ByteBuffer a1, @Patch.Argument(2) int a2) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.BUFDATA_CALLS]++; GlCounts.C[GlCounts.BUFDATA_BYTES] += a1.remaining(); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL15", methodName = "glBufferData", strictMatch = true)
    public static class BufferDataFloats {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) java.nio.FloatBuffer a1, @Patch.Argument(2) int a2) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.BUFDATA_CALLS]++; GlCounts.C[GlCounts.BUFDATA_BYTES] += a1.remaining() << 2; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL15", methodName = "glBufferData", strictMatch = true)
    public static class BufferDataSize {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) long a1, @Patch.Argument(2) int a2) {
            if (GlCounts.guard.on) GlCounts.C[GlCounts.BUFDATA_CALLS]++;   // size only: storage is allocated, nothing is uploaded
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL15", methodName = "glBufferSubData", strictMatch = true)
    public static class BufferSubDataBytes {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) long a1, @Patch.Argument(2) java.nio.ByteBuffer a2) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.SUBDATA_CALLS]++; GlCounts.C[GlCounts.SUBDATA_BYTES] += a2.remaining(); }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL15", methodName = "glBufferSubData", strictMatch = true)
    public static class BufferSubDataFloats {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) long a1, @Patch.Argument(2) java.nio.FloatBuffer a2) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.SUBDATA_CALLS]++; GlCounts.C[GlCounts.SUBDATA_BYTES] += a2.remaining() << 2; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL15", methodName = "glMapBuffer", strictMatch = true)
    public static class MapBuffer {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) long a2, @Patch.Argument(3) java.nio.ByteBuffer a3) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.MAP_CALLS]++; GlCounts.C[GlCounts.MAP_BYTES] += a2; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL30", methodName = "glMapBufferRange", strictMatch = true)
    public static class MapBufferRange {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) long a1, @Patch.Argument(2) long a2, @Patch.Argument(3) int a3, @Patch.Argument(4) java.nio.ByteBuffer a4) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.MAP_CALLS]++; GlCounts.C[GlCounts.MAP_BYTES] += a2; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glBindTexture", strictMatch = true)
    public static class BindTexture {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1) {
            if (GlCounts.guard.on) GlPatches.onBindTexture(a0, a1);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL15", methodName = "glBindBuffer", strictMatch = true)
    public static class BindBuffer {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1) {
            if (GlCounts.guard.on) GlPatches.onBindBuffer(a0, a1);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL30", methodName = "glBindFramebuffer", strictMatch = true)
    public static class BindFramebuffer {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1) {
            if (GlCounts.guard.on) GlPatches.onBindFramebuffer(a0, a1);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glViewport", strictMatch = true)
    public static class Viewport {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2, @Patch.Argument(3) int a3) {
            if (GlCounts.guard.on) GlPatches.onViewport(a0, a1, a2, a3);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glScissor", strictMatch = true)
    public static class Scissor {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2, @Patch.Argument(3) int a3) {
            if (GlCounts.guard.on) GlPatches.onScissor(a0, a1, a2, a3);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glDepthFunc", strictMatch = true)
    public static class DepthFunc {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0) {
            if (GlCounts.guard.on) GlPatches.onDepthFunc(a0);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glDepthMask", strictMatch = true)
    public static class DepthMask {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) boolean a0) {
            if (GlCounts.guard.on) GlPatches.onDepthMask(a0);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glBlendFunc", strictMatch = true)
    public static class BlendFunc {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1) {
            if (GlCounts.guard.on) GlPatches.onBlendFunc(a0, a1);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glLinkProgram", strictMatch = true)
    public static class LinkProgram {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int a0) {
            if (GlCounts.guard.on) GlPatches.onInvalidate();
        }
    }

    /** Ownership must follow every delete, so this holder is on whenever either upload feature is. */
    @Patch(className = "org.lwjgl.opengl.GL15", methodName = "glDeleteBuffers", strictMatch = true)
    @Uses({"persistentVbo", "vboSizeClasses"})
    public static class DeleteBuffers {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0) { GlPatches.onDeleteBuffer(a0); }
    }

    private static long shaderStartNs;

    public static void onShaderEnter() {
        try { if (Spans.guard.on) shaderStartNs = System.nanoTime(); } catch (Throwable t) { Spans.guard.fail(t); }
    }

    public static void onShaderExit() {
        try {
            long s = shaderStartNs;
            shaderStartNs = 0;
            if (s != 0) Spans.addOff(Spans.SHADER, s, System.nanoTime());
        } catch (Throwable t) { Spans.guard.fail(t); }
    }

    @Patch(className = "zombie.core.opengl.ShaderProgram", methodName = "compile")
    @Uses("spikeSpans")
    public static class ShaderCompile {
        @Patch.OnEnter
        public static void enter() { GlPatches.onShaderEnter(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { GlPatches.onShaderExit(); }
    }
}
