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

    @Patch(className = "org.lwjgl.opengl.GL13", methodName = "glActiveTexture", strictMatch = true)
    public static class ActiveTexture {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.ACTIVE_TEXTURE]++; }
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
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 1; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform1f", strictMatch = true)
    public static class Uniform1f {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) float a1) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 1; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform2f", strictMatch = true)
    public static class Uniform2f {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) float a1, @Patch.Argument(2) float a2) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 2; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform3f", strictMatch = true)
    public static class Uniform3f {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) float a1, @Patch.Argument(2) float a2, @Patch.Argument(3) float a3) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 3; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform4f", strictMatch = true)
    public static class Uniform4f {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) float a1, @Patch.Argument(2) float a2, @Patch.Argument(3) float a3, @Patch.Argument(4) float a4) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 4; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform2i", strictMatch = true)
    public static class Uniform2i {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 2; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform3i", strictMatch = true)
    public static class Uniform3i {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2, @Patch.Argument(3) int a3) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 3; }
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUniform4i", strictMatch = true)
    public static class Uniform4i {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int a0, @Patch.Argument(1) int a1, @Patch.Argument(2) int a2, @Patch.Argument(3) int a3, @Patch.Argument(4) int a4) {
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; GlCounts.C[GlCounts.UNIFORM_FLOATS] += 4; }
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
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.UNIFORM_CALLS]++; }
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
            if (GlCounts.guard.on) { GlCounts.C[GlCounts.BUFDATA_CALLS]++; GlCounts.C[GlCounts.BUFDATA_BYTES] += a1; }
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
}
