package pzbutter;

import java.lang.instrument.Instrumentation;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

/** The single adapter over ZombieBuddy's internal classes and fields (Loader, Config, PatchTransformer, ModApprovalsStore, ZBSVerifier). */
final class ZbAccess {
    static final String LOADER = "me.zed_0xff.zombie_buddy.Loader";

    /** ZombieBuddy's Loader.loadMods(List), made accessible: the one place RetransformBatch's window reaches it. */
    static java.lang.reflect.Method loadModsMethod(String loaderClassName) throws ReflectiveOperationException {
        java.lang.reflect.Method m = Class.forName(loaderClassName, false, ClassLoader.getSystemClassLoader()).getDeclaredMethod("loadMods", java.util.List.class);
        m.setAccessible(true);
        return m;
    }

    private ZbAccess() {}

    static Instrumentation instrumentation() { return instrumentation(LOADER); }

    static Instrumentation instrumentation(String loaderClassName) {
        try {
            var f = Class.forName(loaderClassName, false, ClassLoader.getSystemClassLoader()).getDeclaredField("g_instrumentation");
            f.setAccessible(true);
            Object v = f.get(null);
            if (v instanceof RetransformBatch.Deferring dd) return dd.d;   // zbRetransformBatch's window: PZ Butter's own calls act at once
            return v instanceof Instrumentation i ? i : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** zbRetransformBatch: puts {@code i} into ZombieBuddy's Loader.g_instrumentation. False when that fails. */
    static boolean setInstrumentation(Instrumentation i) { return setInstrumentation(LOADER, i); }

    static boolean setInstrumentation(String loaderClassName, Instrumentation i) {
        try {
            var f = Class.forName(loaderClassName, false, ClassLoader.getSystemClassLoader()).getDeclaredField("g_instrumentation");
            f.setAccessible(true);
            f.set(null, i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Re-applies ZombieBuddy's patches to the holder targets already loaded when PZ Butter's main runs. Classes loaded in
     * an early startup window get neither ZombieBuddy's new-load transform nor its retransform pass, so their holders never
     * install (2026-10-28/31: BaseVehicle, AnimationPlayer, LuaManager$GlobalObject and others; which ones varies run to run).
     * A JVM retransform runs ZombieBuddy's transformer on them again. Returns how many classes were retransformed.
     */
    static int retransformLoadedTargets() { return retransformLoadedTargets(null); }

    /** Our packages with Patch Holders that ZombieBuddy does not read by itself: it takes only the classes directly in mod.info's javaPkgName. */
    static final String HORDE_PACKAGE = "pzbutter.horde";

    /** The crowd engine's own hooks, installed only with horde on: off, the game classes stay without them. */
    static void applyHorde(ClassLoader loader) { me.zed_0xff.zombie_buddy.PatchEngine.applyPatches(HORDE_PACKAGE, loader); }

    /** As above, limited to {@code only} when it is not null (enabled=false: just the dev harness's frame hook). */
    static int retransformLoadedTargets(java.util.Set<String> only) {
        Instrumentation inst = instrumentation();
        if (inst == null) return -1;
        var targets = new java.util.HashSet<String>();
        for (ModCompat.Target t : ModCompat.ours()) if (only == null || only.contains(t.className())) targets.add(t.className());
        retransformTargets = targets;
        return retransform(inst);
    }

    /** The holder targets' class names, and the ones already re-applied (one entry per class). */
    private static java.util.Set<String> retransformTargets;
    private static final java.util.Set<String> retransformed = new java.util.HashSet<>();
    /** Second pass pending: classes that load while the first pass runs miss their new-load patch as well. */
    static volatile boolean secondPass;

    /**
     * One JVM retransform for all of them: a call per class (52 at Main, 2026-11-02 boot JFR) cost ~3 s of the game thread, mostly
     * VM work per call (redefinition, deoptimization), not ZombieBuddy's transformer. If the batch throws, one call per class.
     */
    private static int retransform(Instrumentation inst) {
        var batch = new java.util.ArrayList<Class<?>>();
        for (Class<?> c : inst.getAllLoadedClasses()) {
            if (!retransformTargets.contains(c.getName()) || retransformed.contains(c.getName()) || !inst.isModifiableClass(c)) continue;
            if (WovenJar.keep(c.getName().replace('.', '/'))) continue;   // the jar's copy already holds the patches
            retransformed.add(c.getName());
            batch.add(c);
        }
        secondPass = true;
        if (batch.isEmpty()) return 0;
        try {
            inst.retransformClasses(batch.toArray(new Class<?>[0]));
            return batch.size();
        } catch (Throwable all) {
            int n = 0;
            for (Class<?> c : batch) {
                try { inst.retransformClasses(c); n++; }
                catch (Throwable t) { Log.say("patches: retransform " + c.getName() + " failed: " + t); }
            }
            return n;
        }
    }

    /** First frame (main thread): re-apply to the targets loaded while the first pass ran. One flag check afterwards. */
    static void retransformSecondPass() {
        if (!secondPass) return;
        secondPass = false;
        try {
            Instrumentation inst = instrumentation();
            if (inst == null || retransformTargets == null) return;
            long t0 = System.nanoTime();
            int n = retransform(inst);
            secondPass = false;
            Log.say("patches: re-applied to " + n + " more classes at the first frame (" + (System.nanoTime() - t0) / 1_000_000 + " ms)");
            WovenJar.atFirstFrame(JvmJson::init);   // wovenJar (the launcher edit again once the jar is saved)
            ClassReadAhead.start();    // modClassReadAhead (never throws)
        } catch (Throwable t) {
            Log.say("patches: second pass failed: " + t);
        }
    }

    /** The set of mod ids in ZombieBuddy's current mod set, or null when it cannot be read. */
    static java.util.Set<String> modSet() { return modSet(LOADER); }

    static java.util.Set<String> modSet(String loaderClassName) {
        try {
            var f = Class.forName(loaderClassName, false, ClassLoader.getSystemClassLoader()).getDeclaredField("g_curr_modSet");
            f.setAccessible(true);
            Object o = f.get(null);
            if (!(o instanceof java.util.Set<?> s)) return null;
            java.util.Set<String> out = new java.util.HashSet<>();
            for (Object x : s) if (x != null) out.add(String.valueOf(x));
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Loader.g_jarLoadStatus map, or null if unavailable. */
    static Map<?, ?> jarLoadStatus() { return jarLoadStatus(LOADER); }

    static Map<?, ?> jarLoadStatus(String loaderClassName) {
        try {
            Class<?> loader = Class.forName(loaderClassName, false, ZbAccess.class.getClassLoader());
            VarHandle status = Game.lookup(loader).findStaticVarHandle(loader, "g_jarLoadStatus", Map.class);
            return (Map<?, ?>) status.get();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Loader.g_known_jars (every mod jar ZombieBuddy knows). */
    @SuppressWarnings("unchecked")
    static Set<Path> knownJars() throws Exception {
        Field f = me.zed_0xff.zombie_buddy.Loader.class.getDeclaredField("g_known_jars");
        f.setAccessible(true);
        return (Set<Path>) f.get(null);
    }

    /** Active Java mod states from Loader.getActiveJavaMods() + ModFlags.MF_PRELOAD. */
    @SuppressWarnings("unchecked")
    static List<ModJars.State> activeJavaMods() throws Exception {
        Class<?> loader = Class.forName(LOADER, false, ClassLoader.getSystemClassLoader());
        Method m = loader.getDeclaredMethod("getActiveJavaMods");
        m.setAccessible(true);
        int preload = Class.forName("me.zed_0xff.zombie_buddy.ModFlags", false, loader.getClassLoader()).getField("MF_PRELOAD").getInt(null);
        List<ModJars.State> out = new ArrayList<>();
        for (Object s : (List<Object>) m.invoke(null)) {
            Class<?> c = s.getClass();
            Object flags = accessor(c, "flags").invoke(s);
            boolean pre = flags != null && (((Number) accessor(flags.getClass(), "value").invoke(flags)).intValue() & preload) != 0;
            out.add(new ModJars.State((String) accessor(c, "id").invoke(s), (Path) accessor(c, "jarPath").invoke(s),
                (String) accessor(c, "sha256").invoke(s), (Boolean) accessor(c, "decision").invoke(s), pre));
        }
        return out;
    }

    /** ZombieBuddy's approval store: (mod id, jar hash) approved. Unreadable: nothing approved. */
    static BiPredicate<String, String> modApprovals() {
        try {
            Class<?> store = Class.forName("me.zed_0xff.zombie_buddy.ModApprovalsStore", false, ClassLoader.getSystemClassLoader());
            Method load = store.getDeclaredMethod("load");
            load.setAccessible(true);
            Object data = load.invoke(null);
            List<?> mods = (List<?>) data.getClass().getField("mods").get(data);
            Set<String> no = new java.util.HashSet<>();
            for (Object e : mods) {
                Class<?> c = e.getClass();
                if (!c.getField("decision").getBoolean(e)) no.add(c.getField("id").get(e) + "\t" + c.getField("jarHash").get(e));
            }
            // R-310 native: Build42ConsoleFixes, RealWater and ZBetterWorkshopUploadKA load by their ZBS signature, so the store has no
            // decision for the jar of this game version (it holds other hashes of the same ids, from older versions). Entries are only
            // recorded for mods ZombieBuddy let in at that launch, so a jar is "not approved" only when the store says no to this exact jar.
            return approvalFrom(no);
        } catch (Throwable t) {
            Log.say("wovenJarMods: ZombieBuddy's approvals cannot be read, no mod jar is kept: " + t);
            return (id, hash) -> false;
        }
    }

    /** no holds the "id\thash" pairs the store refuses. */
    static BiPredicate<String, String> approvalFrom(Set<String> no) {
        return (id, hash) -> !no.contains(id + "\t" + hash);
    }

    /** ZombieBuddy Config.jsonPath(). */
    static Path configJsonPath() throws Exception {
        Method m = Class.forName("me.zed_0xff.zombie_buddy.Config").getDeclaredMethod("jsonPath");
        m.setAccessible(true);
        return (Path) m.invoke(null);
    }

    /** The flag PatchEngine.applyPatches gives transformPatchClass for this class: true for delegation; null without @Patch. */
    @SuppressWarnings("unchecked")
    static Boolean patchDelegates(Class<?> c) throws Exception {
        Class<?> patch = Class.forName("me.zed_0xff.zombie_buddy.Patch", false, ClassLoader.getSystemClassLoader());
        Object a = c.getAnnotation((Class<java.lang.annotation.Annotation>) patch);
        return a == null ? null : !(Boolean) patch.getMethod("isAdvice").invoke(a);
    }

    /** PatchTransformer's annotation-rewriting visitor: (api, next ClassVisitor, delegation). */
    static java.lang.reflect.Constructor<?> patchRewriter() throws ReflectiveOperationException {
        var c = Class.forName("me.zed_0xff.zombie_buddy.PatchTransformer$1", false, ClassLoader.getSystemClassLoader())
            .getDeclaredConstructor(int.class, net.bytebuddy.jar.asm.ClassVisitor.class, boolean.class);
        c.setAccessible(true);
        return c;
    }

    private static volatile Method transformPatchClassMethod;

    /** PatchTransformer.transformPatchClass(Class, Instrumentation, int, boolean). */
    static Object transformPatchClass(Class<?> c, Instrumentation inst, int verbosity, boolean flag) throws Exception {
        Method m = transformPatchClassMethod;
        if (m == null) {
            m = Class.forName("me.zed_0xff.zombie_buddy.PatchTransformer", false, ClassLoader.getSystemClassLoader())
                .getDeclaredMethod("transformPatchClass", Class.class, Instrumentation.class, int.class, boolean.class);
            m.setAccessible(true);
            transformPatchClassMethod = m;
        }
        return m.invoke(null, c, inst, verbosity, flag);
    }

    /** ZBSVerifier.fetchJavaModZBSHexesFromSteam(SteamID64). */
    @SuppressWarnings("unchecked")
    static List<String> fetchZbsHexes(Object sid) throws Exception {
        Method m = me.zed_0xff.zombie_buddy.ZBSVerifier.class.getDeclaredMethod("fetchJavaModZBSHexesFromSteam", sid.getClass());
        m.setAccessible(true);
        try { return (List<String>) m.invoke(null, sid); }
        catch (InvocationTargetException e) { if (e.getCause() instanceof Exception x) throw x; throw e; }
    }

    /** ZBSVerifier.verify(Path, Path, String, SteamID64, Map). */
    static Object verifyZbs(Path jar, Path zbs, String s, Object sid, Map<?, ?> known) throws Throwable {
        Method m = me.zed_0xff.zombie_buddy.ZBSVerifier.class.getMethod("verify", Path.class, Path.class, String.class,
            sid == null ? me.zed_0xff.zombie_buddy.SteamWorkshop.SteamID64.class : sid.getClass(), Map.class);
        try { return m.invoke(null, jar, zbs, s, sid, known); }
        catch (InvocationTargetException e) { throw e.getCause(); }
    }

    /** Loader.loadZBSContext(Iterable). */
    static Object loadZbsContext(Iterable<?> items) throws Throwable {
        Method m = me.zed_0xff.zombie_buddy.Loader.class.getDeclaredMethod("loadZBSContext", Iterable.class);
        m.setAccessible(true);
        try { return m.invoke(null, items); }
        catch (InvocationTargetException e) { throw e.getCause(); }
    }

    private static Method accessor(Class<?> c, String name) throws NoSuchMethodException {
        Method m = c.getDeclaredMethod(name);
        m.setAccessible(true);
        return m;
    }

    // ---- -Dpzbutter.patchAudit=true|retransform diagnostic (folded from DevAudit) ----

    private static final String[] AUDIT_CLASSES = {
        "zombie.vehicles.BaseVehicle", "zombie.core.skinnedmodel.animation.AnimationPlayer", "zombie.util.CappedConcurrentQueue",
        "zombie.Lua.LuaManager$GlobalObject", "zombie.iso.IsoMetaGrid", "zombie.iso.objects.IsoLightSwitch",
        "zombie.core.textures.TextureFBO", "zombie.audio.FMODParameter", "zombie.entity.util.TimSort",
        "zombie.iso.IsoGridSquare", "zombie.characters.IsoPlayer",
    };
    private static String auditMode;
    private static boolean auditRead;

    static void audit(String where) {
        if (!auditRead) { auditRead = true; auditMode = System.getProperty("pzbutter.patchAudit"); }
        if (auditMode == null) return;
        try {
            Instrumentation inst = instrumentation();
            if (inst == null) { Log.say("patchAudit " + where + ": no ZombieBuddy Instrumentation"); return; }
            var loaded = new HashMap<String, Class<?>>();
            for (Class<?> c : inst.getAllLoadedClasses()) loaded.put(c.getName(), c);
            for (String name : AUDIT_CLASSES) {
                Class<?> c = loaded.get(name);
                Log.say("patchAudit " + where + ": " + name + " loaded=" + (c != null)
                    + (c == null ? "" : " modifiable=" + inst.isModifiableClass(c) + " loader=" + c.getClassLoader()));
            }
            if (!"retransform".equals(auditMode) || !"main".equals(where)) return;
            for (String name : AUDIT_CLASSES) {
                Class<?> c = loaded.get(name);
                if (c == null || !inst.isModifiableClass(c)) continue;
                try { inst.retransformClasses(c); Log.say("patchAudit retransform " + name + ": ok"); }
                catch (Throwable t) { Log.say("patchAudit retransform " + name + ": " + t); }
            }
        } catch (Throwable t) {
            Log.say("patchAudit " + where + ": " + t);
        }
    }
}
