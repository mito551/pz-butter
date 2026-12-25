package pzbutter;

import java.nio.ByteBuffer;
import java.util.HashMap;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL41C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.system.MemoryUtil;

/**
 * glReadPixels into a buffer makes a threaded driver finish all queued work first: 0.3 ms a frame for Viewpoint's six small copies (2026-12-25), and so do glReadnPixels and
 * glGetTextureSubImage. A compute shader that writes the same numbers into the same buffer is queued like a draw. Each kind of copy is done both ways once and compared; a card
 * that disagrees keeps glReadPixels. Calls the GL*C classes, which our own hooks do not see: everything touched is put back or used by nobody else. Render thread.
 */
final class VpCopies {
    private VpCopies() {}

    private static final int TEXTURE_2D = 3553, COLOUR = 0x8CE0, READ = 0x8CA8, READ_BINDING = 0x8CAA, DRAW_BINDING = 0x8CA6, CURRENT_PROGRAM = 0x8B8D, PACK = 0x88EB, STORAGE = 0x90D2;
    private static final int GROUP = 64;
    /** For the processor, a uniform buffer, a buffer to fetch from, and the shader of the next copy. */
    private static final int READERS = 0x4000 | 0x4 | 0x200 | 0x2000;
    /** Framebuffer -> the texture whose first level it draws colour into. */
    private static final HashMap<Integer, Integer> textures = new HashMap<>();
    private static int program, unit, slot, compared;
    private static boolean made;

    static void attached(int target, int at, int kind, int texture, int level) {
        int fb = NoSync.state.answer(target == READ ? READ_BINDING : DRAW_BINDING);
        if (at != COLOUR || fb <= 0) return;
        if (kind == TEXTURE_2D && level == 0) textures.put(fb, texture);
        else textures.remove(fb);
    }

    /** The texture glReadPixels would read now, or 0 when that or the program to go back to is not known. */
    static int source() {
        if (!NoSync.guard.on || !NoSync.stateGuard.on || NoSync.programs.answer(CURRENT_PROGRAM) < 0) return 0;
        return textures.getOrDefault(NoSync.state.answer(READ_BINDING), 0);
    }

    /** Numbers per pixel, 0 for single bytes, -1 for what the program does not write. */
    static int numbers(int format, int type) {
        if (type == 5121) return format == 6403 ? 0 : -1;
        return type != 5126 ? -1 : format == 6403 ? 1 : format == 33319 ? 2 : format == 6408 ? 4 : -1;
    }

    /** What the copy fills, in units of four bytes. */
    static int words(int w, int h, int numbers) { return numbers == 0 ? (w * h + 3) / 4 : w * h * numbers; }

    /** Queues the copy of the lower left w * h pixels to the start of the buffer bound to GL_PIXEL_PACK_BUFFER; false: glReadPixels has to do it. The buffer holds whole words. */
    static boolean queued(int buffer, int w, int h, int format, int type) {
        int numbers = numbers(format, type), from = source();
        if (numbers < 0 || from == 0 || buffer == 0) return false;
        if (!made) { made = true; program = make(); }
        if (program == 0) return false;
        run(buffer, from, w, h, numbers);
        if ((compared & 1 << numbers) == 0) {
            compared |= 1 << numbers;
            if (!same(buffer, w, h, format, type, numbers == 0 ? w * h : 4 * words(w, h, numbers))) {
                Log.say("vp.readbacksMapped: this card copies pixels differently in a compute shader, glReadPixels stays");
                program = 0;
                return false;
            }
        }
        return true;
    }

    private static void run(int buffer, int from, int w, int h, int numbers) {
        int before = NoSync.programs.answer(CURRENT_PROGRAM);
        GL20C.glUseProgram(program);
        GL20C.glUniform3i(0, w, h, numbers);
        GL45C.glBindTextureUnit(unit, from);
        GL44C.glBindBuffersBase(STORAGE, slot, new int[] {buffer});   // leaves the general binding alone, glBindBufferBase would not
        GL43C.glDispatchCompute((words(w, h, numbers) + GROUP - 1) / GROUP, 1, 1);
        GL42C.glMemoryBarrier(READERS);
        GL20C.glUseProgram(before);
    }

    private static int make() {
        if (!GL.getCapabilities().OpenGL45) return 0;
        unit = GL11C.glGetInteger(0x8B4D) - 1;   // the last texture unit and the last storage slot: nobody else's
        slot = GL11C.glGetInteger(0x90DD) - 1;
        int sampler = GL33C.glGenSamplers();     // the textures have no smaller levels; with their own filter they might count as incomplete
        GL33C.glSamplerParameteri(sampler, 10241, 9728);
        GL33C.glSamplerParameteri(sampler, 10240, 9728);
        GL33C.glBindSampler(unit, sampler);
        int p = GL41C.glCreateShaderProgramv(0x91B9, """
            #version 450
            layout(local_size_x = %d) in;
            layout(binding = %d) uniform sampler2D from;
            layout(std430, binding = %d) writeonly buffer To { uint to[]; };
            layout(location = 0) uniform ivec3 shape;
            vec4 pixel(int i) { return texelFetch(from, ivec2(i %% shape.x, i / shape.x), 0); }
            void main() {
                int i = int(gl_GlobalInvocationID.x), pixels = shape.x * shape.y, n = shape.z;
                if (n > 0) { if (i < pixels * n) to[i] = floatBitsToUint(pixel(i / n)[i %% n]); return; }
                if (i * 4 >= pixels) return;
                uint four = 0u;
                for (int k = 0; k < 4 && i * 4 + k < pixels; k++) four |= uint(round(clamp(pixel(i * 4 + k).x, 0.0, 1.0) * 255.0)) << (8 * k);
                to[i] = four;
            }
            """.formatted(GROUP, unit, slot));
        if (p != 0 && GL20C.glGetProgrami(p, 0x8B82) != 0) return p;
        Log.say("vp.readbacksMapped: no compute shader for the copies, glReadPixels stays: " + (p == 0 ? "" : GL20C.glGetProgramInfoLog(p)));
        return 0;
    }

    private static boolean same(int buffer, int w, int h, int format, int type, int bytes) {
        ByteBuffer ours = MemoryUtil.memAlloc(bytes), theirs = MemoryUtil.memAlloc(bytes);
        try {
            GL15C.glGetBufferSubData(PACK, 0L, ours);
            GL15C.glBindBuffer(PACK, 0);
            GL11C.glReadPixels(0, 0, w, h, format, type, theirs);
            GL15C.glBindBuffer(PACK, buffer);
            return ours.equals(theirs);
        } finally { MemoryUtil.memFree(ours); MemoryUtil.memFree(theirs); }
    }

    static void resetForTest() { textures.clear(); program = compared = 0; made = false; }
}
