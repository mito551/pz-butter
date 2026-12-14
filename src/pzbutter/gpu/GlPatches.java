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

    @Guarded("GlCounts.guard")
    public static void onActiveTexture(int unit) {
        GlCounts.C[GlCounts.ACTIVE_TEXTURE]++; if (Threads.render()) GlShadow.activeTexture(unit);
    }

    @Guarded("GlCounts.guard")
    public static void onBindTexture(int target, int id) {
        if (Threads.render()) GlShadow.texture(target, id);
    }

    @Guarded("GlCounts.guard")
    public static void onBindBuffer(int target, int id) {
        GlCounts.C[GlCounts.BUFFER_BIND]++; if (Threads.render()) GlShadow.buffer(target, id);
    }

    @Guarded("GlCounts.guard")
    public static void onBindFramebuffer(int target, int id) {
        GlCounts.C[GlCounts.FBO_BIND]++; if (Threads.render()) GlShadow.framebuffer(target, id);
    }

    @Guarded("GlCounts.guard")
    public static void onViewport(int x, int y, int w, int h) {
        GlCounts.C[GlCounts.VIEWPORT]++; if (Threads.render()) GlShadow.viewport(x, y, w, h);
    }

    @Guarded("GlCounts.guard")
    public static void onScissor(int x, int y, int w, int h) {
        GlCounts.C[GlCounts.SCISSOR]++; if (Threads.render()) GlShadow.scissor(x, y, w, h);
    }

    @Guarded("GlCounts.guard")
    public static void onDepthFunc(int func) {
        if (Threads.render()) GlShadow.depthFunc(func);
    }

    @Guarded("GlCounts.guard")
    public static void onDepthMask(boolean on) {
        if (Threads.render()) GlShadow.depthMask(on);
    }

    @Guarded("GlCounts.guard")
    public static void onBlendFunc(int s, int d) {
        if (Threads.render()) GlShadow.blendFunc(s, d);
    }

    @Guarded("GlCounts.guard")
    public static void onPop() {
        if (Threads.render()) GlShadow.popped();
    }

    @Guarded("GlCounts.guard")
    public static void onProgram(int id) {
        if (Threads.render()) GlShadow.program(id);
    }

    @Guarded("GlCounts.guard")
    public static void onUniformF(int loc, float a, float b, float c, float d, int n) {
        if (GlShadow.uniforms && Threads.render()) GlShadow.uniform(loc, a, b, c, d, n);
    }

    @Guarded("GlCounts.guard")
    public static void onUniformI(int loc, int a, int b, int c, int d, int n) {
        if (GlShadow.uniforms && Threads.render()) GlShadow.uniformI(loc, a, b, c, d, n);
    }

    @Guarded("GlCounts.guard")
    public static void onDeleteBuffer(int id) {
        GlBuffers.deleted(id);
        if (Threads.render()) GlShadow.bufferDeleted(id);
    }

    /** A program link or a context reset: every shadowed value is unknown until set again. Render thread. */
    @Guarded("GlCounts.guard")
    public static void onInvalidate() {
        if (Threads.render()) GlShadow.invalidate();
    }

    @Patch(className = "org.lwjgl.opengl.GL13", methodName = "glActiveTexture", strictMatch = true)
    @Uses({"glCounters", "gpu"})
    public static class ActiveTexture {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0) {
            GlShadow.tcActive(a0);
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
    @Uses({"glCounters", "gpu"})
    public static class BindTexture {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1) {
            if (GlShadow.tcGuard.on) GlShadow.tcBind(a0, a1);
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
    @Uses({"glCounters", "bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class BindFramebuffer {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1) {
            if (GlCounts.guard.on) GlPatches.onBindFramebuffer(a0, a1);
        }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1) {
            if (NoSync.stateGuard.on && NoSync.guard.on) NoSync.onBindFramebuffer(a0, a1);
        }
    }

    /** C-317: a pop restores state with no bind call: the shadow forgets what it knew. */
    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glPopAttrib", strictMatch = true)
    @Uses({"glCounters"})
    public static class PopAttrib {
        @Patch.OnEnter
        public static void enter() {
            if (GlCounts.guard.on) GlPatches.onPop();
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glPopClientAttrib", strictMatch = true)
    @Uses({"glCounters"})
    public static class PopClientAttrib {
        @Patch.OnEnter
        public static void enter() {
            if (GlCounts.guard.on) GlPatches.onPop();
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glViewport", strictMatch = true)
    @Uses({"glCounters", "bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class Viewport {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2, @Patch.Argument(3) int a3) {
            if (GlCounts.guard.on) GlPatches.onViewport(a0, a1, a2, a3);
        }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2, @Patch.Argument(3) int a3) {
            if (NoSync.stateGuard.on && NoSync.guard.on) NoSync.onViewport(a0, a1, a2, a3);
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

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUseProgram", strictMatch = true)
    @Uses({"glCounters", "gpu", "bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class UseProgram {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0) {
            if (GlShadow.ucGuard.on) GlShadow.ucUse();
        }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int a0) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.PROGRAM]++; GlPatches.onProgram(a0); }
            if (NoSync.guard.on) NoSync.onUseProgram(a0);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glLinkProgram", strictMatch = true)
    @Uses({"glCounters", "bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class LinkProgram {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int a0) {
            if (GlCounts.guard.on) GlPatches.onInvalidate();
            if (NoSync.guard.on) NoSync.onProgramGone(a0);
        }
    }

    /** Ownership must follow every delete, so this holder is on whenever either upload feature is. */
    @Patch(className = "org.lwjgl.opengl.GL15", methodName = "glDeleteBuffers", strictMatch = true)
    @Uses({"gpu"})
    public static class DeleteBuffers {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0) { GlPatches.onDeleteBuffer(a0); }
    }

    private static long shaderStartNs;

    @Guarded("Spans.guard")
    public static void onShaderEnter() {
        if (Spans.guard.on) shaderStartNs = System.nanoTime();
    }

    @Guarded("Spans.guard")
    public static void onShaderExit() {
        long s = shaderStartNs;
        shaderStartNs = 0;
        if (s != 0) Spans.addOff(Spans.SHADER, s, System.nanoTime());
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
