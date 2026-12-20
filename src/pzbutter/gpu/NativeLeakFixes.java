package pzbutter;

import java.lang.invoke.VarHandle;
import java.lang.ref.Cleaner;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import me.zed_0xff.zombie_buddy.Patch;
import org.lwjgl.system.MemoryUtil;

/**
 * nativeShaderLeakFix (audit M-01, M-02): ShaderPropertyBlock.SetShader dropped the buffer memRealloc returned (the old
 * pointer was freed or moved, the field kept it), called memRealloc(null) after a non-instanced shader, and never freed
 * the buffer when the block was collected without SetShader(null); ShaderBuffer.Release cleared its memAlloc'ed buffer
 * without freeing it. Subclasses (InstancedBuffer) allocate through BufferUtils, so only the exact ShaderBuffer class is freed.
 */
@On(Threads.Kind.ANY)
public final class NativeLeakFixes {
    public static final Guard guard = new Guard("nativeShaderLeakFix");

    /** Allocator seam: the tests count calls; the default is LWJGL's memAlloc family. */
    public interface Ops {
        ByteBuffer alloc(int size);
        ByteBuffer realloc(ByteBuffer old, int size);
        void free(ByteBuffer b);
    }

    static final Ops LWJGL = new Ops() {
        public ByteBuffer alloc(int size) { return MemoryUtil.memAlloc(size); }
        public ByteBuffer realloc(ByteBuffer old, int size) { return MemoryUtil.memRealloc(old, size); }
        public void free(ByteBuffer b) { MemoryUtil.memFree(b); }
    };
    static volatile Ops ops = LWJGL;

    private static final Cleaner CLEANER = Cleaner.create();

    /** The native buffer of one block. The cleaner holds this, never the block; free is idempotent. */
    static final class Cell {
        ByteBuffer buf;
        synchronized void set(ByteBuffer b) { buf = b; }
        synchronized void free() { if (buf != null) { ByteBuffer b = buf; buf = null; ops.free(b); } }
    }

    // ponytail: one synchronized weak map lookup per SetShader; upgrade: an added field on ShaderPropertyBlock via Rewrites
    private static final Map<Object, Cell> cells = Collections.synchronizedMap(new WeakHashMap<>());

    static Cell cellOf(Object block) {
        synchronized (cells) {
            Cell c = cells.get(block);
            if (c == null) { c = new Cell(); cells.put(block, c); CLEANER.register(block, c::free); }
            return c;
        }
    }

    /** The buffer a block holds after switching shader: instanced grows or allocates, anything else frees. Returns the new buffer or null. */
    static ByteBuffer next(Ops o, Cell cell, ByteBuffer cur, boolean instanced, int size) {
        ByteBuffer out;
        if (instanced) out = cur != null ? o.realloc(cur, size) : o.alloc(size);
        else { if (cur != null) o.free(cur); out = null; }
        cell.set(out);
        return out;
    }

    private static VarHandle SHADER, DATA, PARAMS;

    @Guarded("guard")
    public static void init() {
        SHADER = Game.field(zombie.core.rendering.ShaderPropertyBlock.class, "shader", zombie.core.skinnedmodel.shader.Shader.class);
        DATA = Game.field(zombie.core.rendering.ShaderPropertyBlock.class, "data", ByteBuffer.class);
        PARAMS = Game.field(zombie.core.rendering.ShaderPropertyBlock.class, "parameters", HashMap.class);
        if (SHADER == null || DATA == null || PARAMS == null || Game.field(zombie.core.rendering.ShaderBuffer.class, "data", ByteBuffer.class) == null) return;
        guard.arm();
    }

    /** skipOn for ShaderPropertyBlock.SetShader: the stock body with the buffer kept. True = handled. */
    @Guarded(value = "guard", orElse = "false", check = true)
    @SuppressWarnings("unchecked")
    public static boolean onSetShader(Object blockObj, Object shaderObj) {
        var block = (zombie.core.rendering.ShaderPropertyBlock) blockObj;
        var shader = (zombie.core.skinnedmodel.shader.Shader) shaderObj;
        var cur = (zombie.core.skinnedmodel.shader.Shader) SHADER.get(block);
        if (shader == cur) return true;
        var params = (HashMap<String, zombie.core.rendering.ShaderParameter>) PARAMS.get(block);
        for (var kvp : params.entrySet()) kvp.getValue().offset = -1;
        boolean inst = shader != null && shader.isInstanced();
        var bd = inst ? shader.instancedData.GetBufferData() : null;
        DATA.set(block, next(ops, cellOf(block), (ByteBuffer) DATA.get(block), inst, inst ? bd.GetSize() : 0));
        if (inst) for (var kvp : bd.parameters.entrySet()) params.put(kvp.getKey(), new zombie.core.rendering.ShaderParameter(kvp.getValue()));
        SHADER.set(block, shader);
        return true;
    }

    private static VarHandle SB_DATA;

    /** Release exit: free the buffer of an exact ShaderBuffer (a subclass owns a BufferUtils buffer the JVM frees). */
    @Guarded("guard")
    public static void onShaderBufferRelease(Object buffer) {
        if (SB_DATA == null) SB_DATA = Game.field(zombie.core.rendering.ShaderBuffer.class, "data", ByteBuffer.class);
        var sb = (zombie.core.rendering.ShaderBuffer) buffer;
        SB_DATA.set(sb, releaseData(sb.getClass(), zombie.core.rendering.ShaderBuffer.class, (ByteBuffer) SB_DATA.get(sb), ops));
    }

    /** The data field after Release: freed and null for the exact class, untouched for a subclass; idempotent. */
    static ByteBuffer releaseData(Class<?> actual, Class<?> exact, ByteBuffer d, Ops o) {
        if (actual != exact || d == null) return d;
        o.free(d);
        return null;
    }

    static void resetForTest() { ops = LWJGL; cells.clear(); guard.rearm(); }

    @Patch(className = "zombie.core.rendering.ShaderPropertyBlock", methodName = "SetShader")
    @Uses({"nativeShaderLeakFix"})
    public static class SetShader {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object shader) { return NativeLeakFixes.onSetShader(self, shader); }
    }

    @Patch(className = "zombie.core.rendering.ShaderBuffer", methodName = "Release")
    @Uses({"nativeShaderLeakFix"})
    public static class Release {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { NativeLeakFixes.onShaderBufferRelease(self); }
    }
}
