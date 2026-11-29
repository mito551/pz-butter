package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * Plan 9 hooks (sprite buffers and GPU): one holder per game method. Advice is inlined into the game class, so it reaches only public
 * members: each holder's advice is one call into a public static shim here, which catches its own Throwable into the feature's Guard.
 * Every shim returns at its first static read while its key is off.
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
        Features.run("GpuStats", GpuStats::init);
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
    @Uses({"vboSizeClasses", "gpuStats"})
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
    @Uses({"smartTextureRelease", "gpuStats"})
    public static class SmartCalculate {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { GpuPatches.onSmartCalculate(self); }
    }

    /**
     * VBORenderer.setFormat exit (also after its early return, when the format is unchanged): installs the wider batch buffers
     * once a batch is empty, and keeps numElements at the installed size.
     */
    public static void onVboFormat(Object self) {
        if (!BatchSize.guard.on || self == null) return;
        try { BatchSize.afterSetFormat(self); }
        catch (Throwable t) { BatchSize.guard.fail(t); }
    }

    @Patch(className = "zombie.core.opengl.VBORenderer", methodName = "setFormat")
    @Uses({"vboBatchKb"})
    public static class VboFormat {
        @Patch.OnExit
        public static void exit(@Patch.This Object self) { GpuPatches.onVboFormat(self); }
    }

    // ---- persistentVbo ----

    /**
     * GLVertexBufferObject.map() entry: true serves the batch from a persistently mapped storage (the buffer's id and binding are set
     * here and the buffer waits in {@code pending} for the exit advice) and skips the game's body. Any failure sends this buffer back to the
     * game's own storage first (a persistent name must never meet the game's map()), then lets the game's body run.
     */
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

    /** GLVertexBufferObject.map() exit: the persistent buffer when the enter served one, else the game's answer. */
    public static java.nio.ByteBuffer onMapExit(java.nio.ByteBuffer ret) {
        java.nio.ByteBuffer p = PersistentVbo.pending;
        if (p == null || !glThread()) return ret;
        PersistentVbo.pending = null;
        return p;
    }

    /** GLVertexBufferObject.unmap() entry: true for a buffer served by map() above (persistent mappings stay mapped). */
    public static boolean onUnmapEnter(Object self) {
        if (!PersistentVbo.anyAttached || !glThread()) return false;
        try {
            if (!PersistentVbo.unmap(self)) return false;
            PersistentVbo.unmapSkipped = true;
            return true;
        } catch (Throwable t) { PersistentVbo.guard.fail(t); return false; }
    }

    /** GLVertexBufferObject.unmap() exit: true (the game's answer for a buffer that is not mapped) when the enter skipped the body. */
    public static boolean onUnmapExit(boolean ret) {
        if (!PersistentVbo.unmapSkipped || !glThread()) return ret;
        PersistentVbo.unmapSkipped = false;
        return true;
    }

    /** SpriteRenderer$RingBuffer.render() exit, per-batch fence mode only. */
    public static void onRingRendered(Object ring) {
        if (!PersistentVbo.anyAttached || PersistentVbo.frameSync || ring == null || !glThread()) return;
        try { PersistentVbo.afterRingRender(ring); }
        catch (Throwable t) { PersistentVbo.guard.fail(t); PersistentVbo.batchFailed(); }
    }

    /** SpriteRenderer.postRender entry, render thread: the GPU timer's frame start (bakeBudgetGpu). */
    public static void onRenderFrameStart() {
        if (!GpuTimer.guard.on || !glThread()) return;
        try { GpuTimer.frameBegin(); }
        catch (Throwable t) { GpuTimer.guard.fail(t); }
    }

    /** Display.swapBuffers entry, render thread (after DeliveryPatches' own thread test). */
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

    /** Display.swapBuffers exit, render thread: the frame's fence and the poll for the signalled ones. */
    public static void onSwapDone() {
        if (PersistentVbo.anyAttached) {
            try { PersistentVbo.onSwap(); }
            catch (Throwable t) { PersistentVbo.guard.fail(t); }
        }
        if (GpuStats.guard.on) {
            try { GpuStats.tick(); }
            catch (Throwable t) { GpuStats.guard.fail(t); }
        }
    }

    /** map() with no argument only (strictMatch with no @Argument, research Surprise 4): map(int) has no caller and stays the game's. */
    @Patch(className = "zombie.core.VBO.GLVertexBufferObject", methodName = "map", strictMatch = true)
    @Uses({"persistentVbo", "gpuStats"})
    public static class VboMap {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return GpuPatches.onMapEnter(self); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) java.nio.ByteBuffer ret) { ret = GpuPatches.onMapExit(ret); }
    }

    @Patch(className = "zombie.core.VBO.GLVertexBufferObject", methodName = "unmap")
    @Uses({"persistentVbo", "gpuStats"})
    public static class VboUnmap {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) { return GpuPatches.onUnmapEnter(self); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) boolean ret) { ret = GpuPatches.onUnmapExit(ret); }
    }

    @Patch(className = "zombie.core.SpriteRenderer$RingBuffer", methodName = "render")
    @Uses({"persistentVbo", "gpuStats"})
    public static class RingRender {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.This Object self) { GpuPatches.onRingRendered(self); }
    }

    // ---- bakeNoSync, bakeNoSyncCheck ----
    // Each enter that skips the driver call leaves its answer in NoSync.pendingKind / pendingInt for its own exit (same thread, nothing
    // runs between them); an exit takes only the kind it expects and only on the GL thread, so no other thread's call can pick one up.

    private static boolean pend(int kind, int answer) {
        NoSync.pendingInt = answer;
        NoSync.pendingKind = kind;
        return true;
    }

    private static boolean pending(int kind) {
        if (NoSync.pendingKind != kind || !glThread()) return false;
        NoSync.pendingKind = NoSync.K_NONE;
        return true;
    }

    private static void mismatch(String what, int record, int driver) {
        if (NoSync.checker.log())
            Log.say("bakeNoSync: the " + what + " record said " + record + ", the driver " + driver);
    }

    /** GL11.glGenTextures()I entry: true hands out a pooled name and skips the driver. */
    public static boolean onGenTexture() {
        if (!NoSync.guard.on || !glThread()) return false;
        try {
            int n = NoSync.textures.take();
            if (n <= 0) return false;
            NoSync.namesPooled++;
            return pend(NoSync.K_TEXTURE, n);
        } catch (Throwable t) { NoSync.guard.fail(t); return false; }
    }

    public static int onGenTextureExit(int ret) { return pending(NoSync.K_TEXTURE) ? NoSync.pendingInt : ret; }

    /** GLFramebufferObject30.glGenFramebuffers()I entry. */
    public static boolean onGenFramebuffer() {
        if (!NoSync.guard.on || !glThread()) return false;
        try {
            int n = NoSync.framebuffers.take();
            if (n <= 0) return false;
            NoSync.namesPooled++;
            return pend(NoSync.K_FRAMEBUFFER, n);
        } catch (Throwable t) { NoSync.guard.fail(t); return false; }
    }

    public static int onGenFramebufferExit(int ret) { return pending(NoSync.K_FRAMEBUFFER) ? NoSync.pendingInt : ret; }

    /** GLFramebufferObject30.glGenRenderbuffers()I entry. */
    public static boolean onGenRenderbuffer() {
        if (!NoSync.guard.on || !glThread()) return false;
        try {
            int n = NoSync.renderbuffers.take();
            if (n <= 0) return false;
            NoSync.namesPooled++;
            return pend(NoSync.K_RENDERBUFFER, n);
        } catch (Throwable t) { NoSync.guard.fail(t); return false; }
    }

    public static int onGenRenderbufferExit(int ret) { return pending(NoSync.K_RENDERBUFFER) ? NoSync.pendingInt : ret; }

    /** TextureFBO.initInternal entry: the attachment shape of the framebuffer being built (-1 when there is no colour texture). */
    public static void onFboInitEnter(Object color, Object depth, boolean depthRb) {
        if (!NoSync.guard.on || !glThread()) return;
        try {
            long key = -1;
            if (color instanceof zombie.interfaces.ITexture c) {
                boolean dt = depth instanceof zombie.interfaces.ITexture;
                int dw = 0, dh = 0;
                if (dt) { zombie.interfaces.ITexture d = (zombie.interfaces.ITexture) depth; dw = d.getWidthHW(); dh = d.getHeightHW(); }
                key = NoSync.ShapeMemo.key(c.getWidthHW(), c.getHeightHW(), dt, dw, dh, depthRb);
            }
            NoSync.shapes.enter(key);
        } catch (Throwable t) { NoSync.guard.fail(t); }
    }

    /** TextureFBO.initInternal exit (also when it throws). */
    public static void onFboInitExit() {
        if (!NoSync.guard.on || !glThread()) return;
        try { NoSync.shapes.exit(); }
        catch (Throwable t) { NoSync.guard.fail(t); }
    }

    /** GLFramebufferObject30.glCheckFramebufferStatus entry: inside initInternal, a shape the driver has called complete is complete. */
    public static boolean onFboStatus() {
        if (!NoSync.guard.on || !glThread()) return false;
        try {
            long k = NoSync.shapes.current;
            if (k < 0 || !NoSync.shapes.complete(k)) return false;
            NoSync.fboAnswered++;
            return pend(NoSync.K_STATUS, NoSync.FRAMEBUFFER_COMPLETE);
        } catch (Throwable t) { NoSync.guard.fail(t); return false; }
    }

    public static int onFboStatusExit(int ret) {
        if (NoSync.pendingKind != NoSync.K_STATUS && !NoSync.guard.on) return ret;
        if (!glThread()) return ret;
        try {
            if (pending(NoSync.K_STATUS)) {
                int a = NoSync.pendingInt;
                if (NoSync.check && NoSync.checker.due()) {
                    int d = NoSync.driverStatusForTest.getAsInt();
                    if (d != a) {
                        mismatch("framebuffer shape", a, d);
                        NoSync.shapes.forget(NoSync.shapes.current);
                        return d;
                    }
                }
                return a;
            }
            NoSync.asked++;
            NoSync.shapes.remember(NoSync.shapes.current, ret);
        } catch (Throwable t) { NoSync.guard.fail(t); }
        return ret;
    }

    /** GL20.glGetUniformLocation(int, CharSequence) entry: a location remembered for this program and name. */
    public static boolean onUniform(int program, CharSequence name) {
        if (!NoSync.guard.on || !glThread()) return false;
        try {
            int loc = NoSync.uniforms.get(program, name);
            if (loc == NoSync.UniformCache.MISS) return false;
            NoSync.uniformsAnswered++;
            return pend(NoSync.K_UNIFORM, loc);
        } catch (Throwable t) { NoSync.guard.fail(t); return false; }
    }

    public static int onUniformExit(int program, CharSequence name, int ret) {
        if (NoSync.pendingKind != NoSync.K_UNIFORM && !NoSync.guard.on) return ret;
        if (!glThread()) return ret;
        try {
            if (pending(NoSync.K_UNIFORM)) {
                int a = NoSync.pendingInt;
                if (NoSync.check && NoSync.checker.due()) {
                    int d = NoSync.driverUniformForTest.applyAsInt(program, name);
                    if (d != a) {
                        mismatch("uniform location", a, d);
                        NoSync.uniforms.put(program, name, d);
                        return d;
                    }
                }
                return a;
            }
            NoSync.asked++;
            NoSync.uniforms.put(program, name, ret);
        } catch (Throwable t) { NoSync.guard.fail(t); }
        return ret;
    }

    /** GL20.glLinkProgram / glDeleteProgram exit: the program's remembered locations are no longer valid. */
    public static void onProgramGone(int program) {
        if (!NoSync.guard.on || !glThread()) return;
        try { NoSync.uniforms.drop(program); NoSync.programs.gone(program); }
        catch (Throwable t) { NoSync.guard.fail(t); }
    }

    /** GL20.glUseProgram exit. */
    public static void onUseProgram(int program) {
        if (GlCounts.guard.on) { GlCounts.C[GlCounts.PROGRAM]++; GlPatches.onProgram(program); }
        if (!NoSync.guard.on || !glThread()) return;
        try {
            NoSync.programs.used(program);
            // the first use of each program is asked of the driver: a rejected glUseProgram leaves the old program bound
            if (program > 0 && NoSync.programs.confirmed.add(program)
                    && NoSync.driverIntegerForTest.applyAsInt(NoSync.CURRENT_PROGRAM) != program) {
                NoSync.programs.confirmed.remove(program);
                NoSync.programs.forget();
            }
        } catch (Throwable t) { NoSync.guard.fail(t); }
    }

    /** GL11.glGetInteger entry: GL_CURRENT_PROGRAM from the record when it is known. */
    public static boolean onGetInteger(int pname) {
        if (!NoSync.guard.on || !glThread()) return false;
        try {
            int a = NoSync.programs.answer(pname);
            if (a == NoSync.UniformCache.MISS && NoSync.stateGuard.on) {
                a = NoSync.state.answer(pname);
                if (a != NoSync.UniformCache.MISS) NoSync.stateAnswered++;
            } else if (a != NoSync.UniformCache.MISS) NoSync.programAnswered++;
            if (a == NoSync.UniformCache.MISS) return false;
            return pend(NoSync.K_INTEGER, a);
        } catch (Throwable t) { NoSync.guard.fail(t); return false; }
    }

    /** GL30.glBindFramebuffer(II)V exit (the GL43 and GLFramebufferObject30 names resolve to it): the binding the game just set. */
    public static void onBindFramebuffer(int target, int fb) {
        if (!NoSync.stateGuard.on || !NoSync.guard.on || !glThread()) return;
        try { NoSync.state.bound(target, fb); }
        catch (Throwable t) { NoSync.stateGuard.fail(t); }
    }

    /** GL30.glDeleteFramebuffers, any overload: a deleted framebuffer that was bound leaves the default one bound, so the record is dropped. */
    public static void onDeleteFramebuffers() {
        if (!NoSync.stateGuard.on || !glThread()) return;
        try { NoSync.state.forgetBindings(); }
        catch (Throwable t) { NoSync.stateGuard.fail(t); }
    }

    /** GL11.glViewport(IIII)V exit. */
    public static void onViewport(int x, int y, int w, int h) {
        if (!NoSync.stateGuard.on || !NoSync.guard.on || !glThread()) return;
        try { NoSync.state.viewport(x, y, w, h); }
        catch (Throwable t) { NoSync.stateGuard.fail(t); }
    }

    /** GL11.glGetIntegerv(I[I)V entry: GL_VIEWPORT from the record when it is known; true skips the driver. Every 256th answer is checked when asked. */
    public static boolean onGetIntegerv(int pname, int[] out) {
        if (pname != NoSync.StateRecord.VIEWPORT || !NoSync.stateGuard.on || !NoSync.guard.on || !glThread()) return false;
        try {
            if (!NoSync.state.copyViewport(out)) return false;
            NoSync.stateAnswered++;
            if (NoSync.check && NoSync.checker.due()) {
                int[] d = new int[4];
                NoSync.driverViewportForTest.accept(d);
                if (!java.util.Arrays.equals(d, java.util.Arrays.copyOf(out, 4))) {
                    if (NoSync.checker.log()) Log.say("bakeNoSync: the viewport record said " + java.util.Arrays.toString(java.util.Arrays.copyOf(out, 4)) + ", the driver " + java.util.Arrays.toString(d));
                    NoSync.state.viewport(d[0], d[1], d[2], d[3]);
                    System.arraycopy(d, 0, out, 0, 4);
                }
            }
            return true;
        } catch (Throwable t) { NoSync.stateGuard.fail(t); return false; }
    }

    public static int onGetIntegerExit(int pname, int ret) {
        if (NoSync.pendingKind != NoSync.K_INTEGER) return ret;
        if (!pending(NoSync.K_INTEGER)) return ret;
        int a = NoSync.pendingInt;
        if (NoSync.check && NoSync.checker.due()) {
            try {
                int d = NoSync.driverIntegerForTest.applyAsInt(pname);
                if (d != a) {
                    if (pname == NoSync.CURRENT_PROGRAM) {
                        mismatch("current shader", a, d);
                        NoSync.programs.used(d);
                    } else {
                        mismatch(pname == NoSync.StateRecord.DRAW_BINDING ? "draw framebuffer" : "read framebuffer", a, d);
                        if (pname == NoSync.StateRecord.DRAW_BINDING) NoSync.state.draw = d; else NoSync.state.read = d;
                    }
                    return d;
                }
            } catch (Throwable t) { NoSync.guard.fail(t); }
        }
        return a;
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glGenTextures", strictMatch = true)
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "gpuStats"})
    public static class GenTextures {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return GpuPatches.onGenTexture(); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = GpuPatches.onGenTextureExit(ret); }
    }

    @Patch(className = "zombie.core.textures.GLFramebufferObject30", methodName = "glGenFramebuffers")
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "gpuStats"})
    public static class GenFramebuffers {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return GpuPatches.onGenFramebuffer(); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = GpuPatches.onGenFramebufferExit(ret); }
    }

    @Patch(className = "zombie.core.textures.GLFramebufferObject30", methodName = "glGenRenderbuffers")
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "gpuStats"})
    public static class GenRenderbuffers {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return GpuPatches.onGenRenderbuffer(); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = GpuPatches.onGenRenderbufferExit(ret); }
    }

    /** Private (ITexture colour, ITexture depth, boolean depthRenderbuffer)V. */
    @Patch(className = "zombie.core.textures.TextureFBO", methodName = "initInternal")
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "gpuStats"})
    public static class FboInit {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object color, @Patch.Argument(1) Object depth, @Patch.Argument(2) boolean depthRb) {
            GpuPatches.onFboInitEnter(color, depth, depthRb);
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { GpuPatches.onFboInitExit(); }
    }

    @Patch(className = "zombie.core.textures.GLFramebufferObject30", methodName = "glCheckFramebufferStatus")
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "gpuStats"})
    public static class FboStatus {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return GpuPatches.onFboStatus(); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = GpuPatches.onFboStatusExit(ret); }
    }

    /** The (int, CharSequence) overload only: the (int, ByteBuffer) one is not assignable to the bound CharSequence. */
    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glGetUniformLocation")
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "gpuStats"})
    public static class UniformLocation {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int program, @Patch.Argument(1) CharSequence name) { return GpuPatches.onUniform(program, name); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int program, @Patch.Argument(1) CharSequence name, @Patch.Return(readOnly = false) int ret) {
            ret = GpuPatches.onUniformExit(program, name, ret);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glLinkProgram")
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "gpuStats"})
    public static class LinkProgram {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int program) { GpuPatches.onProgramGone(program); }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glDeleteProgram")
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "gpuStats"})
    public static class DeleteProgram {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int program) { GpuPatches.onProgramGone(program); }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUseProgram")
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "gpuStats", "glCounters"})
    public static class UseProgram {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int program) { GpuPatches.onUseProgram(program); }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glGetInteger")
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "bakeNoSyncState", "gpuStats"})
    public static class GetInteger {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int pname) { return GpuPatches.onGetInteger(pname); }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int pname, @Patch.Return(readOnly = false) int ret) { ret = GpuPatches.onGetIntegerExit(pname, ret); }
    }

    @Patch(className = "org.lwjgl.opengl.GL30", methodName = "glBindFramebuffer")
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "bakeNoSyncState", "gpuStats"})
    public static class BindFramebuffer {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int target, @Patch.Argument(1) int fb) { GpuPatches.onBindFramebuffer(target, fb); }
    }

    @Patch(className = "org.lwjgl.opengl.GL30", methodName = "glDeleteFramebuffers")
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "bakeNoSyncState", "gpuStats"})
    public static class DeleteFramebuffers {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit() { GpuPatches.onDeleteFramebuffers(); }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glViewport")
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "bakeNoSyncState", "gpuStats"})
    public static class Viewport {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) int x, @Patch.Argument(1) int y, @Patch.Argument(2) int w, @Patch.Argument(3) int h) { GpuPatches.onViewport(x, y, w, h); }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glGetIntegerv")
    @Uses({"bakeNoSync", "bakeNoSyncCheck", "bakeNoSyncState", "gpuStats"})
    public static class GetIntegerv {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int pname, @Patch.Argument(1) int[] out) { return GpuPatches.onGetIntegerv(pname, out); }
    }

    // ---- glBufferBindCache: the bound buffer per target is remembered and a rebind of the same buffer is
    // skipped. Every bind path the game uses is hooked once: the GL15 bind (which the GL20, GL30, GL43 names and
    // GLBufferObject15 resolve to) and the ARB wrapper (it calls a different function); a delete clears the deleted
    // name on every target. ----

    public static final Guard bcGuard = new Guard("glBufferBindCache");

    /** GL_ELEMENT_ARRAY_BUFFER is part of the bound VAO's state: a VAO switch changes it without a bind call, so it is never cached
     *  (a stale record skipped ImGui's index-buffer bind and the driver crashed in glDrawElementsBaseVertex). */
    static final int ELEMENT_ARRAY = 0x8893;

    static final java.util.HashMap<Integer, Integer> bound = new java.util.HashMap<>();

    static void initBindCache() {
        try {
            // TODO(glBufferBindCache): dead code for now, the setting is ignored. With persistentVbo on, the cache made the stock
            // renderer fault the GPU (Xid 13, Shader Program Header error, run 2026-11-16 13:53; same session with the cache off was clean
            // for 12 minutes). Find the bind it wrongly skips (suspect: GL30.glBindBufferBase in ShaderBuffer changes the generic binding
            // without passing the hook), verify with a debug check that queries the real binding on each skip, then re-enable the key.
            // PZO has no bind cache, and ours measured about 12 % slower, so it may never come back.
            bcGuard.on = false;
            bound.clear();
        } catch (Throwable t) {
            bcGuard.fail(t);
        }
    }

    public static boolean sameBind(int target, int buffer) {
        if (!bcGuard.on || target == ELEMENT_ARRAY) return false;
        Integer cur = bound.get(target);
        return cur != null && cur.intValue() == buffer;
    }

    public static void bindThrough(int target, int buffer) {
        if (!bcGuard.on || target == ELEMENT_ARRAY) return;
        bound.put(target, buffer);
    }

    public static void deleted(int buffer) {
        if (!bcGuard.on) return;
        bound.values().removeIf(v -> v.intValue() == buffer);
    }

    /** The bind advice face: true skips the stock bind (same buffer already bound). */
    public static boolean onBind(int target, int buffer) {
        if (!bcGuard.on) return false;
        try {
            if (sameBind(target, buffer)) return true;
            bindThrough(target, buffer);
            return false;
        } catch (Throwable t) {
            bcGuard.fail(t);
            return false;
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL15", methodName = "glBindBuffer")
    @Uses({"glBufferBindCache"})
    public static class Gl15Bind {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int target, @Patch.Argument(1) int buffer) {
            return onBind(target, buffer);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL15", methodName = "glDeleteBuffers", strictMatch = true)
    @Uses({"glBufferBindCache"})
    public static class Gl15Delete {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int buffer) {
            if (bcGuard.on) {
                try {
                    deleted(buffer);
                } catch (Throwable t) {
                    bcGuard.fail(t);
                }
            }
        }
    }

    // GLBufferObject15.glBindBuffer is not hooked: it calls the hooked GL15.glBindBuffer, and a second hook in the same call chain
    // would find the first one's record and skip the real bind (the buffer never gets bound).

    @Patch(className = "zombie.core.VBO.GLBufferObject15", methodName = "glDeleteBuffers", strictMatch = true)
    @Uses({"glBufferBindCache"})
    public static class Vbo15Delete {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Argument(0) int buffer) {
            if (bcGuard.on) {
                try {
                    deleted(buffer);
                } catch (Throwable t) {
                    bcGuard.fail(t);
                }
            }
        }
    }

    @Patch(className = "zombie.core.VBO.GLBufferObjectARB", methodName = "glBindBuffer")
    @Uses({"glBufferBindCache"})
    public static class VboArbBind {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) int target, @Patch.Argument(1) int buffer) {
            return onBind(target, buffer);
        }
    }

    @Patch(className = "zombie.core.VBO.GLBufferObjectARB", methodName = "glDeleteBuffers", strictMatch = true)
    @Uses({"glBufferBindCache"})
    public static class VboArbDelete {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Argument(0) int buffer) {
            if (bcGuard.on) {
                try {
                    deleted(buffer);
                } catch (Throwable t) {
                    bcGuard.fail(t);
                }
            }
        }
    }

    // ---- uniformCache: 1f/1i uniforms already on the program skip their upload; a program bind clears it ----

    public static final Guard ucGuard = new Guard("uniformCache");

    static void initUc() {
        try {
            ucGuard.arm();
            if (!ucGuard.on) ucClear();
        } catch (Throwable t) {
            ucGuard.fail(t);
        }
    }

    static final java.util.HashMap<Integer, Long> ucF = new java.util.HashMap<>();
    static final java.util.HashMap<Integer, Long> ucI = new java.util.HashMap<>();

    static void ucClear() {
        ucF.clear();
        ucI.clear();
    }

    /** The glUseProgram advice face: the cache means the CURRENT program only. */
    public static void ucUse() {
        if (!ucGuard.on) return;
        try {
            ucClear();
        } catch (Throwable t) {
            ucGuard.fail(t);
        }
    }

    /** True when the exact same value is already uploaded at that location. kind: true = 1f, false = 1i. */
    public static boolean ucSame(int location, float v, boolean kind) {
        if (!ucGuard.on) return false;
        try {
            java.util.HashMap<Integer, Long> m = kind ? ucF : ucI;
            long raw = kind ? (long) Float.floatToRawIntBits(v) : (long) v;
            Long cur = m.get(location);
            return cur != null && cur.longValue() == raw;
        } catch (Throwable t) {
            ucGuard.fail(t);
            return false;
        }
    }

    public static void ucThrough(int location, float v, boolean kind) {
        if (!ucGuard.on) return;
        try {
            (kind ? ucF : ucI).put(location, kind ? (long) Float.floatToRawIntBits(v) : (long) v);
        } catch (Throwable t) {
            ucGuard.fail(t);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL20", methodName = "glUseProgram")
    @Uses({"uniformCache"})
    public static class UcUse {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int program) {
            ucUse();
        }
    }

    // the ShaderUniformSetter.invoke advice reads the private slots through cached Fields
    static java.lang.reflect.Field ucLocation, ucType, ucF1, ucI1;

    static synchronized void ucReflect() throws Exception {
        if (ucLocation != null) return;
        Class<?> c = zombie.core.opengl.ShaderUniformSetter.class;
        ucLocation = c.getDeclaredField("location");
        ucType = c.getDeclaredField("type");
        ucF1 = c.getDeclaredField("f1");
        ucI1 = c.getDeclaredField("i1");
        for (java.lang.reflect.Field f : new java.lang.reflect.Field[] {ucLocation, ucType, ucF1, ucI1}) f.setAccessible(true);
    }

    /**
     * The invoke advice face: true = skip the stock body (a 1f/1i already on the program); anything else stocks it.
     */
    public static boolean ucInvoke(Object self) {
        if (!ucGuard.on) return false;
        try {
            ucReflect();
            int ord = ((Enum<?>) ucType.get(self)).ordinal(); // 1 = 1f, 2 = 1i (the game's tableswitch order)
            if (ord == 1) {
                int loc = ucLocation.getInt(self);
                if (ucSame(loc, ucF1.getFloat(self), true)) return true;
                ucThrough(loc, ucF1.getFloat(self), true);
                return false;
            }
            if (ord == 2) {
                int loc = ucLocation.getInt(self);
                if (ucSame(loc, (float) ucI1.getInt(self), false)) return true;
                ucThrough(loc, (float) ucI1.getInt(self), false);
                return false;
            }
            return false;
        } catch (Throwable t) {
            ucGuard.fail(t);
            return false;
        }
    }

    @Patch(className = "zombie.core.opengl.ShaderUniformSetter", methodName = "invoke")
    @Uses({"uniformCache"})
    public static class UcInvoke {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            return ucInvoke(self);
        }
    }

    // ---- texParamCache: texture parameters are re-sent only when they change for that texture;
    // the bound name per target is tracked from the game's own bind, and a delete drops the entries. ----

    public static final Guard tcGuard = new Guard("texParamCache");

    static void initTc2() {
        try {
            tcGuard.arm();
            if (!tcGuard.on) tcClearAll();
        } catch (Throwable t) {
            tcGuard.fail(t);
        }
    }

    static final java.util.HashMap<Long, Integer> tcBound = new java.util.HashMap<>();   // (unit, target) -> name
    static int tcUnit = 33984;   // GL_TEXTURE0, the GL default
    static long tcName = 33; // test name: any int the tests use freely

    static final java.util.HashMap<Long, Integer> tcParams = new java.util.HashMap<>();

    static void tcClearAll() {
        tcBound.clear();
        tcParams.clear();
    }

    public static void tcBind(int target, int name) {
        if (!tcGuard.on) return;
        try {
            tcBound.put(((long) tcUnit << 32) | target, name);
        } catch (Throwable t) {
            tcGuard.fail(t);
        }
    }

    /** Tracked with the key off too, so the unit is right whenever the cache is on. */
    public static void tcActive(int unit) {
        tcUnit = unit;
    }

    public static void tcDeleted2(int name) {
        if (!tcGuard.on) return;
        try {
            tcParams.keySet().removeIf(k -> (k >>> 32) == (name & 0xffffffffL));
        } catch (Throwable t) {
            tcGuard.fail(t);
        }
    }

    public static boolean tcParam(int name, int target, int pname, int value) {
        if (!tcGuard.on) return false;
        long key = ((long) name << 32) | ((long) (pname & 0xffff) << 16) | (target & 0xffff);
        Integer cur = tcParams.get(key);
        return cur != null && cur.intValue() == value;
    }

    public static void tcParamThrough(int name, int target, int pname, int value) {
        if (!tcGuard.on) return;
        long key = ((long) name << 32) | ((long) (pname & 0xffff) << 16) | (target & 0xffff);
        tcParams.put(key, value);
    }

    /** The param advice face: true = skip the stock send (same value for that texture already sent). */
    public static boolean onParam(int target, int pname, int value) {
        if (!tcGuard.on) return false;
        try {
            Integer name = tcBound.get(((long) tcUnit << 32) | target);
            if (name == null) {   // the send reaches a texture we cannot name: no recorded value is safe any more
                tcParams.clear();
                return false;
            }
            if (tcParam(name, target, pname, value)) return true;
            tcParamThrough(name, target, pname, value);
            return false;
        } catch (Throwable t) {
            tcGuard.fail(t);
            return false;
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glBindTexture")
    @Uses({"texParamCache"})
    public static class TcBind {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int target, @Patch.Argument(1) int name) {
            tcBind(target, name);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL13", methodName = "glActiveTexture", strictMatch = true)
    @Uses({"texParamCache"})
    public static class TcActive {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int unit) {
            tcActive(unit);
        }
    }

    // the game's own queued path (IndieGL.glTexParameteriActual) ends here too: one skip hook only
    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glTexParameteri")
    @Uses({"texParamCache"})
    public static class TcParam {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int target, @Patch.Argument(1) int pname, @Patch.Argument(2) int value) {
            return onParam(target, pname, value);
        }
    }

    @Patch(className = "org.lwjgl.opengl.GL11", methodName = "glDeleteTextures", strictMatch = true)
    @Uses({"texParamCache"})
    public static class TcDelete {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) int name) {
            if (tcGuard.on) {
                try {
                    tcDeleted2(name);
                } catch (Throwable t) {
                    tcGuard.fail(t);
                }
            }
        }
    }

    // ---- spriteDrawReuse: GenericSpriteRenderState.releaseUnusedSprites keeps the sprite draw objects for reuse instead of
    // nulling them for GC. The slots carry their fields into the next user, so reuse is opt-in and the in-game checks watch it. ----

    /** Core + holder state, guarded like every other hook. */
    public static final Guard spriteReuseGuard = new Guard("spriteDrawReuse");

    static void initSpriteReuse() {
        try {
            spriteReuseGuard.arm();
        } catch (Throwable t) {
            spriteReuseGuard.fail(t);
        }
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

    /**
     * releaseUnusedSprites without the null-out: the live count still shrinks (so the next frames stop using the tail), but the objects
     * stay in the array for the next CheckSpriteSlots allocation to find and reuse. Returns true when the advice must skip the stock body.
     */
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
    @Uses({"spriteDrawReuse"})
    public static class SpriteReuse {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object state) {
            if (!spriteReuseGuard.on) return false;
            try {
                return spriteReuseKeep(state);
            } catch (Throwable t) {
                spriteReuseGuard.fail(t);
                return false;
            }
        }
    }
}