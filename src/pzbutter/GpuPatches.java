package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * Plan 9 hooks (sprite buffers and GPU): thin {@code @Patch} adapters delegating to {@link UploadSizer}, {@link SmartRelease},
 * {@link BatchSize}, {@link NoSync}, {@link GlShadow}, and {@link GpuTimer}. Shared LWJGL state hooks
 * ({@code glUseProgram}, {@code glLinkProgram}, {@code glActiveTexture}, {@code glBindTexture}, {@code glBindFramebuffer},
 * {@code glViewport}) live once in {@link GlPatches}.
 */
@On(Threads.Kind.ANY)
public final class GpuPatches {
    private GpuPatches() {}

    public static void init() {
        Features.run("BatchSize", BatchSize::init);
        Features.run("UploadSizer", UploadSizer::init);
        Features.run("NoSync", NoSync::init);
        Features.run("GpuTimer", GpuTimer::init);
        Features.run("EarlyZ", EarlyZ::init);
        Features.run("GpuStats", GpuStats::init);   // @dev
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

    /** SmartTexture.calculate entry: the texture it is about to replace, or null when there is nothing to give back. */
    public static Object smartBefore(Object self) {
        return SmartRelease.guard.on && self != null ? ((zombie.core.textures.SmartTexture) self).result : null;
    }

    /** SmartTexture.calculate exit: the replaced texture goes back to the combiner's pool. */
    public static void smartAfter(Object self, Object old) {
        if (!SmartRelease.guard.on || self == null) return;
        try { SmartRelease.replaced((zombie.core.textures.SmartTexture) self, (zombie.core.textures.Texture) old); }
        catch (Throwable t) { SmartRelease.guard.fail(t); }
    }

    @Patch(className = "zombie.core.textures.SmartTexture", methodName = "calculate")
    @Uses({"gpu", "gpuStats"})
    public static class SmartCalculate {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Local("old") Object old) { old = GpuPatches.smartBefore(self); }
        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Local("old") Object old) { GpuPatches.smartAfter(self, old); }
    }

    /** SmartTexture.destroy entry: this one needs no watching any more. */
    public static void onSmartDestroy(Object self) {
        if (!SmartRelease.guard.on || self == null) return;
        try { SmartRelease.destroyed((zombie.core.textures.SmartTexture) self); }
        catch (Throwable t) { SmartRelease.guard.fail(t); }
    }

    @Patch(className = "zombie.core.textures.SmartTexture", methodName = "destroy")
    @Uses({"gpu", "gpuStats"})
    public static class SmartDestroy {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { GpuPatches.onSmartDestroy(self); }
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
        if (SmartRelease.guard.on) {
            try { SmartRelease.onSwapDone(); }
            catch (Throwable t) { SmartRelease.guard.fail(t); }
        }
        if (VideoMemoryHint.guard.on) {
            try { VideoMemoryHint.onSwapDone(); }
            catch (Throwable t) { VideoMemoryHint.guard.fail(t); }
        }
        if (GpuStats.guard.on) {   // @dev-begin
            try { GpuStats.tick(); }
            catch (Throwable t) { GpuStats.guard.fail(t); }
        }   // @dev-end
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
        public static boolean enter(@Patch.Argument(0) int pname, @Patch.Argument(1) Object out, @Patch.Local("known") boolean known) {
            return known = out instanceof int[] a && NoSync.onGetIntegerv(pname, a) || GlPops.MORE && VpGlShadow.four(pname, out);
        }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int pname, @Patch.Argument(1) Object out, @Patch.Local("known") boolean known) { if (GlPops.MORE && !known) VpGlShadow.learnFour(pname, out); }
    }

    // ---- vp.glStateShadow (state in VpGlShadow; the hooks on binds, depth and scissor live in GlPatches) ----

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glIsEnabled")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class IsEnabled {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int cap, @Patch.Local("known") int known) {
            known = GlPops.MORE ? VpGlShadow.on(cap) : Integer.MIN_VALUE;
            return known != Integer.MIN_VALUE;
        }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int cap, @Patch.Local("known") int known, @Patch.Return(readOnly = false) boolean ret) {
            if (known != Integer.MIN_VALUE) ret = known == 1;
            else if (GlPops.MORE) VpGlShadow.learnOn(cap, ret);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glGetBoolean")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class GetBoolean {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int pname, @Patch.Local("known") int known) {
            known = GlPops.MORE ? VpGlShadow.on(pname) : Integer.MIN_VALUE;
            return known != Integer.MIN_VALUE;
        }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int pname, @Patch.Local("known") int known, @Patch.Return(readOnly = false) boolean ret) {
            if (known != Integer.MIN_VALUE) ret = known == 1;
            else if (GlPops.MORE) VpGlShadow.learnOn(pname, ret);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glClearColor")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class ClearColour {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) float r, @Patch.Argument(1) float g, @Patch.Argument(2) float b, @Patch.Argument(3) float a) { if (GlPops.MORE) VpGlShadow.clearColour(r, g, b, a); }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glGetFloatv")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class GetFloatv {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int pname, @Patch.Argument(1) Object out) { return GlPops.MORE && VpGlShadow.floats(pname, out); }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glIsProgram")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class IsProgram {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int id, @Patch.Local("known") int known) {
            known = GlPops.MORE ? VpGlShadow.program(id) : Integer.MIN_VALUE;
            return known != Integer.MIN_VALUE;
        }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int id, @Patch.Local("known") int known, @Patch.Return(readOnly = false) boolean ret) {
            if (known != Integer.MIN_VALUE) ret = true;
            else if (GlPops.MORE) VpGlShadow.learnProgram(id, ret);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glEnable")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class Enable {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int cap) { if (GlPops.MORE) VpGlShadow.enabled(cap, 1); }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glDisable")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class Disable {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int cap) { if (GlPops.MORE) VpGlShadow.enabled(cap, 0); }
    }

    /** One draw buffer of many: glIsEnabled speaks of the first, so it is asked again. */
    @Patch(className = "org.lwjgl.opengl.GL30", methodName = "glEnablei")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class EnableOne {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int cap) { if (GlPops.MORE) VpGlShadow.enabled(cap, Integer.MIN_VALUE); }
    }

    @Patch(className = "org.lwjgl.opengl.GL30", methodName = "glDisablei")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class DisableOne {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int cap) { if (GlPops.MORE) VpGlShadow.enabled(cap, Integer.MIN_VALUE); }
    }

    @Patch(className = "org.lwjgl.opengl.GL30", methodName = "glBindVertexArray")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BindVertexArray {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int id) { if (GlPops.MORE) VpGlShadow.vertexArray(id); }
    }

    @Patch(className = "org.lwjgl.opengl.GL30", methodName = "glDeleteVertexArrays")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class DeleteVertexArrays {
        @Patch.OnEnter
        public static void enter() { if (GlPops.MORE) VpGlShadow.vertexArray(Integer.MIN_VALUE); }
    }

    @Patch(className = "org.lwjgl.opengl.GL45", methodName = "glBindTextureUnit")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BindTextureUnit {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int unit) { if (GlPops.MORE) VpGlShadow.unitsBound(unit, 1); }
    }

    @Patch(className = "org.lwjgl.opengl.GL44", methodName = "glBindTextures")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BindTextures {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int first) { if (GlPops.MORE) VpGlShadow.unitsBound(first, 192); }
    }

    @Patch(className = "org.lwjgl.opengl.GL15", methodName = "glDeleteBuffers")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class DeleteAnyBuffers {
        @Patch.OnEnter
        public static void enter() { if (GlPops.MORE) VpGlShadow.buffersDeleted(); }
    }

    /** One name, a buffer or an array of names: advice bound to one kind does not fit the other two. */
    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glDeleteTextures")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class DeleteAnyTextures {
        @Patch.OnEnter
        public static void enter(@Patch.AllArguments Object[] args) { if (GlPops.MORE) VpGlShadow.deletedAll(args[0]); }
    }

    @Patch(className = "org.lwjgl.opengl.GL30", methodName = "glBindBufferBase")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BindBufferBase {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int target, @Patch.Argument(1) int place, @Patch.Argument(2) int id) { if (GlPops.MORE) VpGlShadow.bufferAt(target, place, id); }
    }

    @Patch(className = "org.lwjgl.opengl.GL30", methodName = "glBindBufferRange")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BindBufferRange {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int target, @Patch.Argument(1) int place, @Patch.Argument(2) int id) { if (GlPops.MORE) VpGlShadow.bufferAt(target, place, id); }
    }

    @Patch(className = "org.lwjgl.opengl.GL44", methodName = "glBindBuffersBase")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BindBuffersBase {
        @Patch.OnEnter
        public static void enter() { if (GlPops.MORE) VpGlShadow.storageUnknown(); }
    }

    @Patch(className = "org.lwjgl.opengl.GL44", methodName = "glBindBuffersRange")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BindBuffersRange {
        @Patch.OnEnter
        public static void enter() { if (GlPops.MORE) VpGlShadow.storageUnknown(); }
    }

    @Patch(className = "org.lwjgl.opengl.GL33", methodName = "glBindSampler")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BindSampler {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int unit, @Patch.Argument(1) int id) { if (GlPops.MORE) VpGlShadow.sampler(unit, id); }
    }

    @Patch(className = "org.lwjgl.opengl.GL44", methodName = "glBindSamplers")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BindSamplers {
        @Patch.OnEnter
        public static void enter() { if (GlPops.MORE) VpGlShadow.samplersUnknown(); }
    }

    @Patch(className = "org.lwjgl.opengl.GL33", methodName = "glDeleteSamplers")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class DeleteSamplers {
        @Patch.OnEnter
        public static void enter() { if (GlPops.MORE) VpGlShadow.samplersUnknown(); }
    }

    @Patch(className = "org.lwjgl.opengl.GL14", methodName = "glBlendFuncSeparate")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BlendFuncSeparate {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int from, @Patch.Argument(1) int to, @Patch.Argument(2) int alphaFrom, @Patch.Argument(3) int alphaTo) { if (GlPops.MORE) VpGlShadow.blend(from, to, alphaFrom, alphaTo); }
    }

    @Patch(className = "org.lwjgl.opengl.GL14", methodName = "glBlendEquation")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BlendEquation {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int mode) { if (GlPops.MORE) VpGlShadow.equation(mode, mode); }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glBlendEquationSeparate")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BlendEquationSeparate {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int colour, @Patch.Argument(1) int alpha) { if (GlPops.MORE) VpGlShadow.equation(colour, alpha); }
    }

    @Patch(className = "org.lwjgl.opengl.GL40", methodName = "glBlendFunci")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BlendFuncOne {
        @Patch.OnEnter
        public static void enter() { if (GlPops.MORE) VpGlShadow.blend(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE); }
    }

    @Patch(className = "org.lwjgl.opengl.GL40", methodName = "glBlendFuncSeparatei")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BlendFuncSeparateOne {
        @Patch.OnEnter
        public static void enter() { if (GlPops.MORE) VpGlShadow.blend(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE); }
    }

    @Patch(className = "org.lwjgl.opengl.GL40", methodName = "glBlendEquationi")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BlendEquationOne {
        @Patch.OnEnter
        public static void enter() { if (GlPops.MORE) VpGlShadow.equation(Integer.MIN_VALUE, Integer.MIN_VALUE); }
    }

    @Patch(className = "org.lwjgl.opengl.GL40", methodName = "glBlendEquationSeparatei")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class BlendEquationSeparateOne {
        @Patch.OnEnter
        public static void enter() { if (GlPops.MORE) VpGlShadow.equation(Integer.MIN_VALUE, Integer.MIN_VALUE); }
    }

    @Patch(className = "org.lwjgl.opengl.GL30", methodName = "glGetIntegeri")
    @Uses({"modViewpoint", "bakes", "bakeNoSyncCheck"})
    public static class GetIntegerAt {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int name, @Patch.Argument(1) int place, @Patch.Local("known") int known) {
            known = GlPops.MORE ? VpGlShadow.integerAt(name, place) : Integer.MIN_VALUE;
            return known != Integer.MIN_VALUE;
        }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int name, @Patch.Argument(1) int place, @Patch.Local("known") int known, @Patch.Return(readOnly = false) int ret) {
            if (known != Integer.MIN_VALUE) ret = known;
            else if (GlPops.MORE) VpGlShadow.learnAt(name, place, ret);
        }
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

    /**
     * One name, an IntBuffer or an int[]: every way to free a name must be seen, or the next texture under that name never gets its settings.
     * TextureID and RenderThread use the buffer (C-376), Viewpoint the array (its occlusion target was incomplete after a size change).
     */
    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glDeleteTextures")
    @Uses({"gpu"})
    public static class TcDelete {
        @Patch.OnEnter
        public static void enter(@Patch.AllArguments Object[] args) { GlShadow.tcDeletedAll(args[0]); }
    }

    // ---- spriteDrawReuse ----

    public static final Guard spriteReuseGuard = Guard.auto("spriteDrawReuse");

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
