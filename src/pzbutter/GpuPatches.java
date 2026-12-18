package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * Plan 9 hooks (sprite buffers and GPU): thin {@code @Patch} adapters delegating to {@link UploadSizer}, {@link SmartRelease},
 * {@link BatchSize}, {@link PersistentVbo}, {@link NoSync}, {@link GlShadow}, and {@link GpuTimer}. Shared LWJGL state hooks
 * ({@code glUseProgram}, {@code glLinkProgram}, {@code glActiveTexture}, {@code glBindTexture}, {@code glBindFramebuffer},
 * {@code glViewport}) live once in {@link GlPatches}.
 */
@On(Threads.Kind.ANY)
public final class GpuPatches {
    private GpuPatches() {}

    public static void init() {
        Features.run("SmartRelease", SmartRelease::init);
        Features.run("BatchSize", BatchSize::init);
        Features.run("UploadSizer", UploadSizer::init);
        Features.run("PersistentVbo", PersistentVbo::init);
        Features.run("NoSync", NoSync::init);
        Features.run("GpuTimer", GpuTimer::init);
        Features.run("EarlyZ", EarlyZ::init);
        Features.run("GpuStats", GpuStats::init);   // @dev
        initSpriteReuse();
    }

    /** True on the thread that owns the GL context: the render thread, once the first swap has set it. */
    static boolean glThread() {
        Thread r = PresentLog.renderThread;
        return r != null && Thread.currentThread() == r;
    }

    /** GLVertexBufferObject.bufferData entry: true uploads the batch into size-class storage here and skips the game's upload. */
    public static boolean onBufferData(Object self, java.nio.ByteBuffer data) {
        if (!UploadSizer.guard.on) return false;
        if (!glThread()) { UploadSizer.passed++; return false; }
        try { return UploadSizer.upload(self, data); }
        catch (Throwable t) { UploadSizer.guard.fail(t); return false; }
    }

    @Patch(className = "zombie.core.VBO.GLVertexBufferObject", methodName = "bufferData")
    @Uses({"gpu", "gpuStats"})
    public static class BufferData {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) java.nio.ByteBuffer data) { return GpuPatches.onBufferData(self, data); }
    }

    /** SmartTexture.calculate entry, before the game's monitor: the old composite goes back to the combiner's pool. */
    public static void onSmartCalculate(Object self) {
        if (!SmartRelease.guard.on || self == null) return;
        try { SmartRelease.beforeCalculate((zombie.core.textures.SmartTexture) self); }
        catch (Throwable t) { SmartRelease.guard.fail(t); }
    }

    @Patch(className = "zombie.core.textures.SmartTexture", methodName = "calculate")
    @Uses({"gpu", "gpuStats"})
    public static class SmartCalculate {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { GpuPatches.onSmartCalculate(self); }
    }

    /** VBORenderer.setFormat exit: installs the wider batch buffers once a batch is empty. */
    public static void onVboFormat(Object self) {
        if (!BatchSize.guard.on || self == null) return;
        try { BatchSize.afterSetFormat(self); }
        catch (Throwable t) { BatchSize.guard.fail(t); }
    }

    @Patch(className = "zombie.core.opengl.VBORenderer", methodName = "setFormat")
    @Uses({"gpu"})
    public static class VboFormat {
        @Patch.OnExit
        public static void exit(@Patch.This Object self) { GpuPatches.onVboFormat(self); }
    }

    // ---- persistentVbo ----

    public static boolean onMapEnter(Object self) {
        if (!PersistentVbo.guard.on && !PersistentVbo.anyAttached) return false;
        if (!glThread()) return false;
        try {
            java.nio.ByteBuffer b = PersistentVbo.map(self);
            if (b == null) return false;
            PersistentVbo.pending = b;
            return true;
        } catch (Throwable t) {
            PersistentVbo.guard.fail(t);
            PersistentVbo.failover(self);
            return false;
        }
    }

    public static java.nio.ByteBuffer onMapExit(java.nio.ByteBuffer ret) {
        java.nio.ByteBuffer p = PersistentVbo.pending;
        if (p == null || !glThread()) return ret;
        PersistentVbo.pending = null;
        return p;
    }

    public static boolean onUnmapEnter(Object self) {
        if (!PersistentVbo.anyAttached || !glThread()) return false;
        try {
            if (!PersistentVbo.unmap(self)) return false;
            PersistentVbo.unmapSkipped = true;
            return true;
        } catch (Throwable t) { PersistentVbo.guard.fail(t); return false; }
    }

    public static boolean onUnmapExit(boolean ret) {
        if (!PersistentVbo.unmapSkipped || !glThread()) return ret;
        PersistentVbo.unmapSkipped = false;
        return true;
    }

    public static void onRingRendered(Object ring) {
        if (!PersistentVbo.anyAttached || PersistentVbo.frameSync || ring == null || !glThread()) return;
        try { PersistentVbo.afterRingRender(ring); }
        catch (Throwable t) { PersistentVbo.guard.fail(t); PersistentVbo.batchFailed(); }
    }

    public static void onRenderFrameStart() {
        if (!GpuTimer.guard.on || !glThread()) return;
        try { GpuTimer.frameBegin(); }
        catch (Throwable t) { GpuTimer.guard.fail(t); }
    }

    public static void onSwapBegin() {
        if (GpuTimer.guard.on && glThread()) {
            try { GpuTimer.frameEnd(); }
            catch (Throwable t) { GpuTimer.guard.fail(t); }
        }
        if (NoSync.guard.on) {
            try { NoSync.topUp(); }
            catch (Throwable t) { NoSync.guard.fail(t); }
        }
    }

    public static void onSwapDone() {
        if (ShaderBinaryCache.guard.on) {
            try { ShaderBinaryCache.drainPendingSaves(); }
            catch (Throwable t) { ShaderBinaryCache.guard.fail(t); }
        }
        if (MipTailStreaming.guard.on) {
            try { MipTailStreaming.drainRenderStep(); }
            catch (Throwable t) { MipTailStreaming.guard.fail(t); }
        }
        if (PersistentVbo.anyAttached) {
            try { PersistentVbo.onSwap(); }
            catch (Throwable t) { PersistentVbo.guard.fail(t); }
        }
        if (GpuStats.guard.on) {   // @dev-begin
            try { GpuStats.tick(); }
            catch (Throwable t) { GpuStats.guard.fail(t); }
        }   // @dev-end
    }

    @Patch(className = "zombie.core.VBO.GLVertexBufferObject", methodName = "map", strictMatch = true)
    @Uses({"gpu", "gpuStats"})
    public static class VboMap {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return GpuPatches.onMapEnter(self); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) java.nio.ByteBuffer ret) { ret = GpuPatches.onMapExit(ret); }
    }

    @Patch(className = "zombie.core.VBO.GLVertexBufferObject", methodName = "unmap")
    @Uses({"gpu", "gpuStats"})
    public static class VboUnmap {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return GpuPatches.onUnmapEnter(self); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) boolean ret) { ret = GpuPatches.onUnmapExit(ret); }
    }

    @Patch(className = "zombie.core.SpriteRenderer$RingBuffer", methodName = "render")
    @Uses({"gpu", "gpuStats"})
    public static class RingRender {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { GpuPatches.onRingRendered(self); }
    }

    // ---- bakeNoSync, bakeNoSyncCheck (logic in NoSync; shared LWJGL state hooks live in GlPatches) ----

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glGenTextures", strictMatch = true)
    @Uses({"bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class GenTextures {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return NoSync.onGenTexture(); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = NoSync.onGenTextureExit(ret); }
    }

    @Patch(className = "zombie.core.textures.GLFramebufferObject30", methodName = "glGenFramebuffers")
    @Uses({"bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class GenFramebuffers {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return NoSync.onGenFramebuffer(); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = NoSync.onGenFramebufferExit(ret); }
    }

    @Patch(className = "zombie.core.textures.GLFramebufferObject30", methodName = "glGenRenderbuffers")
    @Uses({"bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class GenRenderbuffers {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return NoSync.onGenRenderbuffer(); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = NoSync.onGenRenderbufferExit(ret); }
    }

    @Patch(className = "zombie.core.textures.TextureFBO", methodName = "initInternal")
    @Uses({"bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class FboInit {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object color, @Patch.Argument(1) Object depth, @Patch.Argument(2) boolean depthRb) {
            NoSync.onFboInitEnter(color, depth, depthRb);
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { NoSync.onFboInitExit(); }
    }

    @Patch(className = "zombie.core.textures.GLFramebufferObject30", methodName = "glCheckFramebufferStatus")
    @Uses({"bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class FboStatus {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return NoSync.onFboStatus(); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = NoSync.onFboStatusExit(ret); }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glGetUniformLocation")
    @Uses({"bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class UniformLocation {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int program, @Patch.Argument(1) CharSequence name) { return NoSync.onUniform(program, name); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int program, @Patch.Argument(1) CharSequence name, @Patch.Return(readOnly = false) int ret) {
            ret = NoSync.onUniformExit(program, name, ret);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glDeleteProgram")
    @Uses({"bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class DeleteProgram {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int program) { NoSync.onProgramGone(program); }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glGetInteger")
    @Uses({"bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class GetInteger {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int pname) { return NoSync.onGetInteger(pname); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int pname, @Patch.Return(readOnly = false) int ret) { ret = NoSync.onGetIntegerExit(pname, ret); }
    }

    @Patch(className = "org.lwjgl.opengl.GL30", methodName = "glDeleteFramebuffers")
    @Uses({"bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class DeleteFramebuffers {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit() { NoSync.onDeleteFramebuffers(); }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glGetIntegerv")
    @Uses({"bakes", "bakeNoSyncCheck", "gpuStats"})
    public static class GetIntegerv {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int pname, @Patch.Argument(1) int[] out) { return NoSync.onGetIntegerv(pname, out); }
    }

    // ---- uniformCache / texParamCache (state in GlShadow; bind/use hooks live in GlPatches) ----

    @Patch(className = "zombie.core.opengl.ShaderUniformSetter", methodName = "invoke")
    @Uses({"gpu"})
    public static class UcInvoke {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            return GlShadow.ucInvoke(self);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glTexParameteri")
    @Uses({"gpu"})
    public static class TcParam {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int target, @Patch.Argument(1) int pname, @Patch.Argument(2) int value) {
            return GlShadow.onParam(target, pname, value);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glDeleteTextures", strictMatch = true)
    @Uses({"gpu"})
    public static class TcDelete {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int name) {
            if (GlShadow.tcGuard.on) {
                try { GlShadow.tcDeleted2(name); }
                catch (Throwable t) { GlShadow.tcGuard.fail(t); }
            }
        }
    }

    /** TextureID and RenderThread free names through the IntBuffer overload (C-376: missed, a reused name kept its old params). */
    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glDeleteTextures", strictMatch = true)
    @Uses({"gpu"})
    public static class TcDeleteBuf {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) java.nio.IntBuffer names) {
            if (GlShadow.tcGuard.on && names != null) {
                try { for (int i = names.position(); i < names.limit(); i++) GlShadow.tcDeleted2(names.get(i)); }
                catch (Throwable t) { GlShadow.tcGuard.fail(t); }
            }
        }
    }

    // ---- spriteDrawReuse ----

    public static final Guard spriteReuseGuard = new Guard("spriteDrawReuse");

    @Guarded("spriteReuseGuard")
    static void initSpriteReuse() {
        spriteReuseGuard.arm();
    }

    static java.lang.reflect.Field suSprite, suLive, suNum;

    static void suFields() throws Exception {
        Class<?> c = zombie.core.sprite.GenericSpriteRenderState.class;
        suSprite = c.getDeclaredField("sprite");
        suSprite.setAccessible(true);
        suLive = c.getDeclaredField("liveSprites");
        suLive.setAccessible(true);
        suNum = c.getDeclaredField("numSprites");
        suNum.setAccessible(true);
    }

    public static boolean spriteReuseKeep(Object state) {
        if (!spriteReuseGuard.on) return false;
        try {
            if (suSprite == null) suFields();
            int num = suNum.getInt(state);
            int live = suLive.getInt(state);
            Object[] arr = (Object[]) suSprite.get(state);
            int n = 0;
            while (n < 8 && live > num) {
                live--;
                n++;
            }
            suLive.setInt(state, live);
            return true;
        } catch (Throwable t) {
            spriteReuseGuard.fail(t);
            return false;
        }
    }

    @Patch(className = "zombie.core.sprite.GenericSpriteRenderState", methodName = "releaseUnusedSprites")
    @Uses({"bakes"})
    public static class SpriteReuse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object state) {
            if (!spriteReuseGuard.on) return false;
            try { return spriteReuseKeep(state); }
            catch (Throwable t) { spriteReuseGuard.fail(t); return false; }
        }
    }
}
