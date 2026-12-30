package pzbutter;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.skinnedmodel.model.ModelInstance;

/**
 * nullModelGuard (SPEC 6.6, OzFastBoot's OzNullModelGuard): ModelSlotRenderData.initModelInst calls model.isReady()
 * on every attached instance; an instance whose model is still null (a freshly spawned NPC) throws, which under
 * Viewpoint turns its 3D view off for the session. The loop gets a copy of the list without null-model instances,
 * only when there is one. Runs on the render thread.
 */
@On(Threads.Kind.ANY)
public final class ModelPatches {
    public static final Guard guard = Guard.auto("nullModelGuard");

    private ModelPatches() {}

    /**
     * The list without null-model instances, or null when nothing needs copying. Never writes the stock list.
     * Advice is inlined into the game class, so this must be public.
     */
    public static ArrayList filterNullModels(ArrayList insts) {
        ArrayList out = null;
        for (int i = 0, n = insts.size(); i < n; i++) {
            Object e = insts.get(i);
            if (e instanceof ModelInstance mi && mi.model == null) {
                if (out == null) {
                    out = new ArrayList(n);
                    for (int j = 0; j < i; j++) out.add(insts.get(j));
                }
            } else if (out != null) {
                out.add(e);
            }
        }
        return out;
    }

    /** hordeBatch: a model drawn outside the pass that flushes the queue is drawn at once (see HordeBatch.immediate). */
    @Patch(className = "zombie.core.rendering.RenderList", methodName = "DrawQueued")
    @Uses({"hordeBatch"})
    public static class HordeQueued {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object slot, @Patch.Argument(1) Object data) { return HordeBatch.immediate(slot, data); }
    }

    @Patch(className = "zombie.core.rendering.RenderList", methodName = "Reset")
    @Uses({"hordeBatch"})
    public static class HordeFlushed {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit() { HordeBatch.flushed(); }
    }

    @Patch(className = "zombie.core.SpriteRenderer", methodName = "postRender")
    @Uses({"hordeBatch"})
    public static class HordeStateEnd {
        @Patch.OnExit(suppress = Throwable.class)
        public static void exit() { HordeBatch.stateEnded(); }
    }

    @Patch(className = "zombie.core.skinnedmodel.model.ModelSlotRenderData", methodName = "initModelInst")
    @Uses({"nullModelGuard"})
    public static class NullModel {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(value = 0, readOnly = false) ArrayList insts) {
            if (!guard.on) return;
            try {
                ArrayList filtered = ModelPatches.filterNullModels(insts);
                if (filtered != null) insts = filtered;   // writable binding: the stock loop reads the copy
            } catch (Throwable t) {
                guard.fail(t);
            }
        }
    }

    /** spikeSpans: a model slot is built once per character; that build is the cost the model category names. */
    @Patch(className = "zombie.core.skinnedmodel.ModelManager", methodName = "addNewSlot")
    @Uses("spikeSpans")
    public static class SlotInit {
        public static long startNs;

        @Patch.OnEnter
        public static void enter() {
            if (Spans.guard.on) startNs = System.nanoTime();
        }

        @Patch.OnExit(suppress = Throwable.class, onThrowable = Throwable.class)
        public static void exit() {
            if (!Spans.guard.on || startNs == 0) return;
            try {
                Spans.addOff(Spans.MODEL, startNs, System.nanoTime());
            } catch (Throwable t) {
                Spans.guard.fail(t);
            } finally {
                startNs = 0;
            }
        }
    }

    // animFolderMissing (SPEC 6.x): AdvancedAnimator.searchFolders walkFileTree's each mod's AnimSets and
    // actiongroups folders; a missing folder throws NoSuchFileException that the callers catch and log with a
    // stack. A folder that does not exist has no .xml files, so hand back an empty list instead of the walk.

    public static final Guard animFolderGuard = Guard.auto("animFolderMissing");

    private static final java.util.concurrent.ConcurrentHashMap<String, Boolean> DIR_EXISTS = new java.util.concurrent.ConcurrentHashMap<>();

    /** True when the walk target does not exist (null or a broken path stays stock). Consults BootDirs & memoizes (with parent negative caching) to avoid repeated stat syscalls. */
    public static boolean skipFolder(java.nio.file.Path dir) {
        if (dir == null) return false;
        String p = dir.toString();
        if (BootDirs.active()) {
            int r = BootDirs.isDir(p);
            if (r >= 0) return r == 0;
        }
        Boolean ex = DIR_EXISTS.get(p);
        if (ex != null) return !ex;
        // Parent negative-cache: if the immediate parent does not exist, no child can exist (avoids 20-50 stats/mod without bloating DIR_EXISTS)
        java.nio.file.Path parent = dir.getParent();
        String pp = parent == null ? null : parent.toString();
        if (pp != null && Boolean.FALSE.equals(DIR_EXISTS.get(pp))) return true;
        boolean exists = java.nio.file.Files.exists(dir, java.nio.file.LinkOption.NOFOLLOW_LINKS);
        if (DIR_EXISTS.size() < 8192) {
            DIR_EXISTS.put(p, exists);
            if (!exists && pp != null && !DIR_EXISTS.containsKey(pp)) {
                DIR_EXISTS.put(pp, java.nio.file.Files.exists(parent, java.nio.file.LinkOption.NOFOLLOW_LINKS));
            }
        }
        return !exists;
    }

    /** What the walk would find in a folder that is not there: nothing. */
    public static java.util.List<String> emptyList() {
        return java.util.Collections.emptyList();
    }

    @Patch(className = "zombie.core.skinnedmodel.advancedanimation.AdvancedAnimator", methodName = "searchFolders")
    @Uses({"animFolderMissing", "bootDirCache"})
    public static class AnimFolder {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(1) java.nio.file.Path dir, @Patch.Local("r") Object r) {
            if (!animFolderGuard.on) return false;
            try {
                if (skipFolder(dir)) { r = emptyList(); return true; }
                return false;
            } catch (Throwable t) {
                animFolderGuard.fail(t);
                return false;
            }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) java.util.List<String> ret, @Patch.Local("r") Object r) {
            if (r != null) ret = (java.util.List<String>) r;
        }
    }

    // modFolderLink: joining a server, the game lists every mod's animation files for its checksum. It resolves symbolic links in the mod folder's
    // own path but not in the paths of the files below it, so behind a link (~/Zomboid pointing into a Proton prefix) no file name gets relative,
    // the lookup fails and Core.ResetLua stops half way: no Lua, no join. Handing it the resolved folder makes both the same.

    public static final Guard folderLinkGuard = Guard.auto("modFolderLink");

    /** The mod folder with links resolved; the same string when there are none or it cannot be read. */
    public static String realFolder(String dir) {
        if (dir == null || !folderLinkGuard.on) return dir;
        try {
            return new File(dir).getCanonicalPath();
        } catch (Throwable t) {
            return dir;
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.advancedanimation.AdvancedAnimator", methodName = "loadModMedia")
    @Uses("modFolderLink")
    public static class ModFolderLink {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(value = 0, readOnly = false) String modDir) {
            modDir = realFolder(modDir);
        }
    }

    // ---- animFolderScope (SPEC 6.x): one AnimationSet.Load call memoizes which state rels exist per walk root;
    // root passes for rels the dirs pass never saw are skipped (the stock dirs visitor itself did the isDirectory check). ----

    public static final Guard scopeGuard = Guard.auto("animFolderScope");

    static volatile boolean animScopeWindow;
    static java.util.HashMap<File, java.util.HashSet<String>> animScopeMemo;

    /** Returned by a dirs visitor when visit must be dropped: the walk for that root and rel never happens. */
    public static final Object ANIM_SCOPE_SKIP = new Object();

    public static void animScopeLoadEnter() {
        if (scopeGuard.on) {
            animScopeWindow = true;
            animScopeMemo = new java.util.HashMap<>();
        }
    }

    public static void animScopeLoadExit() {
        animScopeWindow = false;
        animScopeMemo = null;
    }

    /** Advice face for ZomboidFileSystem.walkGameAndModFilesInternal. Returns the visitor the stock walk should use:
     * the same one (stock), a recording wrapper (dirs pass), or ANIM_SCOPE_SKIP (predicted miss: walk the game's
     * code drops). Never throws.
     */
    public static Object animScopeVisit(File root, String rel, boolean recurse, Object visitor) {
        if (!animScopeWindow || visitor == null || !(rel.startsWith("media/AnimSets/") || rel.startsWith("media/actiongroups/"))) return visitor;
        try {
            if (!recurse) {
                java.util.HashSet<String> seen = animScopeMemo.computeIfAbsent(root, k -> new java.util.HashSet<>());
                final zombie.ZomboidFileSystem.IWalkFilesVisitor stock = (zombie.ZomboidFileSystem.IWalkFilesVisitor) visitor;
                // Stock's own concat (recipe "\1/\1") is rel + "/" + childName: record exactly the rel form the
                // per-state file passes are called with.
                return new zombie.ZomboidFileSystem.IWalkFilesVisitor() {
                    @Override
                    public void visit(java.io.File f, String r) {
                        seen.add(r + "/" + f.getName());
                        stock.visit(f, r);
                    }
                };
            }
            java.util.HashSet<String> seen = animScopeMemo.get(root);
            if (seen != null && !seen.contains(rel)) return ANIM_SCOPE_SKIP;
            return visitor;
        } catch (Throwable t) {
            scopeGuard.fail(t);
            return visitor;
        }
    }

    @Patch(className = "zombie.ZomboidFileSystem", methodName = "walkGameAndModFilesInternal")
    @Uses({"animFolderScope"})
    public static class AnimScope {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(final @Patch.Argument(0) File root, @Patch.Argument(1) String rel,
                @Patch.Argument(2) boolean recurse, @Patch.Argument(value = 3, readOnly = false) zombie.ZomboidFileSystem.IWalkFilesVisitor visitor) {
            if (!scopeGuard.on) return false;
            try {
                Object w = ModelPatches.animScopeVisit(root, rel, recurse, visitor);
                if (w == visitor) return false;
                if (w == ModelPatches.ANIM_SCOPE_SKIP) return true;
                visitor = (zombie.ZomboidFileSystem.IWalkFilesVisitor) w; // writable arg: the dirs pass now records rels
                return false;
            } catch (Throwable t) {
                scopeGuard.fail(t);
                return false;
            }
        }
    }

    // ---- skinnedUniformSkip: the skinned Shader setters skip an upload whose value has not changed
    // (a per-shader last-value table; the values are compared exactly). The direct uniforms (alpha,
    // tint, hue, lighting, rust) and the ShaderProgram-string setters (targetDepth, depth bias, scale,
    // ambient) all ride the same slots. ----

    public static final Guard suGuard = new Guard("skinnedUniformSkip");

    @Guarded("suGuard")
    static void initSkinnedUniform() {
        suGuard.arm();
        if (!suGuard.on) suLast.clear();
    }

    static final java.util.IdentityHashMap<Object, float[]> suLast = new java.util.IdentityHashMap<>();

    static final int SU_SLOTS = 7;      // alpha, scale, depthBias, targetDepth, hue, lightingAmount, rust (1f)
    static final int SU_AMBIENT = 7;    // 3f slots: base index
    static final int SU_TINT = 10;

    static float[] suLastOf(Object s) {
        float[] l = suLast.get(s);
        if (l == null) {
            l = new float[13];
            java.util.Arrays.fill(l, Float.NaN);
            suLast.put(s, l);
        }
        return l;
    }

    @Guarded(value = "suGuard", orElse = "false", check = true)
    public static boolean suSkip1(Object s, int slot, float v) {
        float[] l = suLastOf(s);
        if (l[slot] == v) return true;
        l[slot] = v;
        return false;
    }

    @Guarded(value = "suGuard", orElse = "false", check = true)
    public static boolean suSkip3(Object s, int slot, float a, float b, float c) {
        float[] l = suLastOf(s);
        if (l[slot] == a && l[slot + 1] == b && l[slot + 2] == c) return true;
        l[slot] = a;
        l[slot + 1] = b;
        l[slot + 2] = c;
        return false;
    }

    /** A compiled program starts with every value at 0, alpha too: what was sent to the old one is not in it. */
    @Guarded("suGuard")
    public static void suForget(Object s) { suLast.remove(s); }

    @Patch(className = "zombie.core.skinnedmodel.shader.Shader", methodName = "onProgramCompiled")
    @Uses({"characters"})
    public static class SuCompiled {
        @Patch.OnEnter
        public static void enter(@Patch.This Object s) { suForget(s); }
    }

    @Patch(className = "zombie.core.skinnedmodel.shader.Shader", methodName = "setAlpha")
    @Uses({"characters"})
    public static class SuAlpha {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object s, @Patch.Argument(0) float v) {
            return suSkip1(s, 0, v);
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.shader.Shader", methodName = "setScale")
    @Uses({"characters"})
    public static class SuScale {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object s, @Patch.Argument(0) float v) {
            return suSkip1(s, 1, v);
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.shader.Shader", methodName = "setDepthBias")
    @Uses({"characters"})
    public static class SuDepthBias {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object s, @Patch.Argument(0) float v) {
            return suSkip1(s, 2, v);
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.shader.Shader", methodName = "setTargetDepth")
    @Uses({"characters"})
    public static class SuTargetDepth {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object s, @Patch.Argument(0) float v) {
            return suSkip1(s, 3, v);
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.shader.Shader", methodName = "setHueShift")
    @Uses({"characters"})
    public static class SuHue {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object s, @Patch.Argument(0) float v) {
            return suSkip1(s, 4, v);
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.shader.Shader", methodName = "setLightingAmount")
    @Uses({"characters"})
    public static class SuLightAmt {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object s, @Patch.Argument(0) float v) {
            return suSkip1(s, 5, v);
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.shader.Shader", methodName = "setTextureRustA")
    @Uses({"characters"})
    public static class SuRust {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object s, @Patch.Argument(0) float v) {
            return suSkip1(s, 6, v);
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.shader.Shader", methodName = "setAmbient", strictMatch = true)
    @Uses({"characters"})
    public static class SuAmbient {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object s, @Patch.Argument(0) float a, @Patch.Argument(1) float b, @Patch.Argument(2) float c) {
            return suSkip3(s, SU_AMBIENT, a, b, c);
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.shader.Shader", methodName = "setTint", strictMatch = true)
    @Uses({"characters"})
    public static class SuTint {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object s, @Patch.Argument(0) float a, @Patch.Argument(1) float b, @Patch.Argument(2) float c) {
            return suSkip3(s, SU_TINT, a, b, c);
        }
    }

    // ---- characterMaskLookup: count/fromInt answer from a seeded table ----

    public static final Guard maskGuard = Guard.auto("characterMaskLookup");

    /** The enum's constants, read once. Stock values() clones the backing array on every call. */
    public static volatile zombie.core.skinnedmodel.model.CharacterMask.Part[] PARTS;

    public static zombie.core.skinnedmodel.model.CharacterMask.Part[] partTable() {
        zombie.core.skinnedmodel.model.CharacterMask.Part[] t = PARTS;
        if (t == null) {
            t = zombie.core.skinnedmodel.model.CharacterMask.Part.values();
            PARTS = t;
        }
        return t;
    }

    public static int count() {
        return partTable().length;
    }

    public static zombie.core.skinnedmodel.model.CharacterMask.Part fromInt(int i) {
        zombie.core.skinnedmodel.model.CharacterMask.Part[] t = partTable();
        return i >= 0 && i < t.length ? t[i] : null;
    }

    @Patch(className = "zombie.core.skinnedmodel.model.CharacterMask$Part", methodName = "count")
    @Uses({"characters"})
    public static class MaskCount {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Local("r") Object r) {
            if (!maskGuard.on) return false;
            try {
                r = Integer.valueOf(count());
                return true;
            } catch (Throwable t) {
                maskGuard.fail(t);
                return false;
            }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret, @Patch.Local("r") Object r) {
            if (r != null) ret = (Integer) r;
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.model.CharacterMask$Part", methodName = "fromInt")
    @Uses({"characters"})
    public static class MaskFromInt {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int i, @Patch.Local("r") Object r) {
            if (!maskGuard.on) return false;
            try {
                zombie.core.skinnedmodel.model.CharacterMask.Part p = fromInt(i);
                if (p != null) r = p;
                return true;
            } catch (Throwable t) {
                maskGuard.fail(t);
                return false;
            }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) zombie.core.skinnedmodel.model.CharacterMask.Part ret, @Patch.Local("r") Object r) {
            if (r != null) ret = (zombie.core.skinnedmodel.model.CharacterMask.Part) r;
        }
    }

    // ---- modelPathCache: processModelFileName normalises each input once (SPEC 6.x) ----

    public static final Guard pathGuard = Guard.auto("modelPathCache");

    private static final java.util.concurrent.ConcurrentHashMap<String, String> PATHS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Stock body: replaceAll("\\\\", "/").toLowerCase(Locale.ENGLISH), cached per input. Null declines to stock. */
    public static String normalize(String s) {
        if (s == null) return null;
        return PATHS.computeIfAbsent(s, k -> k.replaceAll("\\\\", "/").toLowerCase(java.util.Locale.ENGLISH));
    }

    @Patch(className = "zombie.core.skinnedmodel.advancedanimation.AnimatedModel", methodName = "processModelFileName")
    @Uses({"loadCache"})
    public static class AnimModelPath {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String s, @Patch.Local("r") Object r) {
            if (!pathGuard.on || s == null) return false;
            try {
                r = normalize(s);
                return true;
            } catch (Throwable t) {
                pathGuard.fail(t);
                return false;
            }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) String ret, @Patch.Local("r") Object r) {
            if (r != null) ret = (String) r;
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.population.PopTemplateManager", methodName = "processModelFileName")
    @Uses({"loadCache"})
    public static class PopModelPath {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) String s, @Patch.Local("r") Object r) {
            if (!pathGuard.on || s == null) return false;
            try {
                r = normalize(s);
                return true;
            } catch (Throwable t) {
                pathGuard.fail(t);
                return false;
            }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) String ret, @Patch.Local("r") Object r) {
            if (r != null) ret = (String) r;
        }
    }

    // ---- animTransformPool: pooled Matrix4f elements for model/skin transform sizing (SPEC 6.8) ----

    public static final Guard atpGuard = Guard.auto("animTransformPool");

    private static final Object POOL_LOCK = new Object();
    private static final java.util.ArrayDeque<org.lwjgl.util.vector.Matrix4f> TRANSFORM_POOL = new java.util.ArrayDeque<>();
    public static final int TRANSFORM_POOL_CAP = 8192;

    /** A pooled transform, or a fresh one when the pool is empty. Threads: one pool, brief synchronized take. */
    public static org.lwjgl.util.vector.Matrix4f matrix() {
        synchronized (POOL_LOCK) {
            org.lwjgl.util.vector.Matrix4f m = TRANSFORM_POOL.pollFirst();
            if (m != null) {
                m.setIdentity(); // stock appends a fresh identity; a recycled one must not carry stale values
                return m;
            }
        }
        return new org.lwjgl.util.vector.Matrix4f();
    }

    /** Return a transform to the pool (owner: this static pool), bounded by the cap. */
    public static void freeMatrix(org.lwjgl.util.vector.Matrix4f m) {
        if (m == null) return;
        synchronized (POOL_LOCK) {
            if (TRANSFORM_POOL.size() < TRANSFORM_POOL_CAP) TRANSFORM_POOL.addLast(m);
        }
    }

    private static void freeRange(org.lwjgl.util.vector.Matrix4f[] old, int from, int to) {
        for (int i = from; i < to; i++) freeMatrix(old[i]);
    }

    /**
     * Stock PZArrayUtil.newInstance(Matrix4f.class, old, n, new Matrix4f()) with pooled elements.
     * Same-size returns old untouched; shrink returns the dropped elements to the pool.
     */
    public static org.lwjgl.util.vector.Matrix4f[] sizedTransforms(org.lwjgl.util.vector.Matrix4f[] old, int n) {
        // Pool.tryRelease nulls non-poolable surplus slots inside the game's shrink loop - free them first
        if (old != null && n < old.length) freeRange(old, n, old.length);
        return (org.lwjgl.util.vector.Matrix4f[]) zombie.util.list.PZArrayUtil
            .newInstance(org.lwjgl.util.vector.Matrix4f.class, old, n, ModelPatches::matrix);
    }

    private static Field fModel, fModelTransforms, fSkinningData, fNeedFirst, fMultiTrack, fReparented, fTwistBones, fCounter;

    private static void apFields() throws Exception {
        if (fModel != null) return;
        Class<?> c = zombie.core.skinnedmodel.animation.AnimationPlayer.class;
        fModel = c.getDeclaredField("model");
        fModelTransforms = c.getDeclaredField("modelTransforms");
        fSkinningData = c.getDeclaredField("skinningData");
        fNeedFirst = c.getDeclaredField("boneTransformsNeedFirstFrame");
        fMultiTrack = c.getDeclaredField("multiTrack");
        fReparented = c.getDeclaredField("reparentedBoneBindings");
        fTwistBones = c.getDeclaredField("twistBones");
        fCounter = c.getDeclaredField("counterRotationBone");
        for (Field f : new Field[] {fModel, fModelTransforms, fSkinningData, fNeedFirst, fMultiTrack, fReparented, fTwistBones, fCounter})
            f.setAccessible(true);
    }

    private static final Field fSkinnedTo, fAnimSkin, fTransforms2, fDirty2;

    static {
        try {
            Class<?> c = Class.forName("zombie.core.skinnedmodel.animation.AnimationPlayer$SkinTransformData");
            fSkinnedTo = c.getDeclaredField("skinnedTo");
            fAnimSkin = c.getDeclaredField("animPlayerSkinningData");
            fTransforms2 = c.getDeclaredField("transforms");
            fDirty2 = c.getDeclaredField("dirty");
            for (Field f : new Field[] {fSkinnedTo, fAnimSkin, fTransforms2, fDirty2}) f.setAccessible(true);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /**
     * Stock AnimationPlayer.initSkinningData body, with modelTransforms pooled. Reads private fields via
     * cached reflection; throws (falling back to stock) before any mutation when lookup fails.
     */
    public static void initSkinning(Object self) throws Exception {
        apFields();
        zombie.core.skinnedmodel.model.Model m = (zombie.core.skinnedmodel.model.Model) fModel.get(self);
        if (m == null || !m.isReady()) return;
        zombie.core.skinnedmodel.model.SkinningData sd = (zombie.core.skinnedmodel.model.SkinningData) m.tag;
        if (sd == null) return;
        Object old = fSkinningData.get(self);
        if (old == sd) return;
        PostBatch.hazard();   // a batch task never sets up a model: the stock body, guarded too, then bails it
        if (old != null) {
            fSkinningData.set(self, null);
            ((zombie.core.skinnedmodel.animation.AnimationMultiTrack) fMultiTrack.get(self)).reset();
        }
        fSkinningData.set(self, sd);
        for (Object o : (java.util.List<?>) fReparented.get(self))
            ((zombie.core.skinnedmodel.animation.AnimationBoneBindingPair) o).setSkinningData(sd);
        for (Object o : (java.util.List<?>) fTwistBones.get(self))
            ((zombie.core.skinnedmodel.animation.AnimationBoneBinding) o).setSkinningData(sd);
        zombie.core.skinnedmodel.animation.AnimationBoneBinding crb =
            (zombie.core.skinnedmodel.animation.AnimationBoneBinding) fCounter.get(self);
        if (crb != null) crb.setSkinningData(sd);
        int n = sd.numBones();
        fModelTransforms.set(self, sizedTransforms((org.lwjgl.util.vector.Matrix4f[]) fModelTransforms.get(self), n));
        zombie.core.skinnedmodel.animation.AnimatorsBoneTransform[] bt =
            (zombie.core.skinnedmodel.animation.AnimatorsBoneTransform[]) zombie.util.list.PZArrayUtil.newInstance(
                zombie.core.skinnedmodel.animation.AnimatorsBoneTransform.class,
                ((zombie.core.skinnedmodel.animation.AnimationPlayer) self).boneTransforms, n,
                zombie.core.skinnedmodel.animation.AnimatorsBoneTransform::alloc);
        ((zombie.core.skinnedmodel.animation.AnimationPlayer) self).boneTransforms = bt;
        for (int i = 0; i < n; i++) {
            if (bt[i] == null) bt[i] = zombie.core.skinnedmodel.animation.AnimatorsBoneTransform.alloc();
            bt[i].setIdentity();
        }
        fNeedFirst.set(self, Boolean.TRUE);
    }

    /** Stock SkinTransformData.setSkinnedTo body, with transforms pooled. */
    public static void setSkinnedPool(Object self, zombie.core.skinnedmodel.model.SkinningData sd) throws Exception {
        if (fSkinnedTo.get(self) == sd) return;
        fDirty2.set(self, Boolean.TRUE);
        fSkinnedTo.set(self, sd);
        fTransforms2.set(self, sizedTransforms((org.lwjgl.util.vector.Matrix4f[]) fTransforms2.get(self), sd.numBones()));
        fAnimSkin.set(self, null);
    }

    @Patch(className = "zombie.core.skinnedmodel.animation.AnimationPlayer", methodName = "initSkinningData")
    @Uses({"characters"})
    public static class AnimSkinning {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            if (!atpGuard.on) return false;
            try {
                initSkinning(self);
                return true;
            } catch (Throwable t) {
                if (t != PostBatch.BAIL) atpGuard.fail(t);
                return false;
            }
        }
    }

    @Patch(className = "zombie.core.skinnedmodel.animation.AnimationPlayer$SkinTransformData", methodName = "setSkinnedTo")
    @Uses({"characters"})
    public static class SkinDataPool {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) zombie.core.skinnedmodel.model.SkinningData sd) {
            if (!atpGuard.on) return false;
            try {
                setSkinnedPool(self, sd);
                return true;
            } catch (Throwable t) {
                atpGuard.fail(t);
                return false;
            }
        }
    }
}