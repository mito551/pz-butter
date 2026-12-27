package pzbutter;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The mod-jar half of ecsLookupFast (was the key modCallSites, merged 2026-12-20): the component-lookup rewrite is also applied inside
 * installed Java mods' classes as they load. R0 (2026-12-03): of the 194 rewrite functions in Rewrites.ALL only EcsFast.rewrite
 * (a component lookup with a class literal becomes one cached call) swaps a call wherever it occurs; the others
 * change a game method's own body or are patches on the game method, which a mod calling that method already gets.
 * <p>Runs only while ecsLookupFast is on (a test can switch just this pass off with -Dpzbutter.noModCallSites=true); only classes
 * from a jar ZombieBuddy put on the class path (never ours); a result that does not verify leaves the class stock with one line.
 * One line per mod jar the first time it changes.
 */
final class ModCallSites {
    private ModCallSites() {}

    static final Guard guard = new Guard("ecsLookupFast");

    /** Is this jar a mod jar ZombieBuddy loaded (and not PZ Butter's own)? A seam: the test swaps it. */
    static volatile Predicate<Path> modJar = ModCallSites::realModJar;

    private static final Set<String> announced = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static void init() {
        guard.arm();
        if (Boolean.getBoolean("pzbutter.noModCallSites")) guard.on = false;   // a test switch for this pass alone; the key covers the game's classes too
        if (!guard.on) return;
        Instrumentation inst = ZbAccess.instrumentation();
        if (inst == null) { Log.say("modCallSites: no Instrumentation, off"); guard.on = false; return; }
        inst.addTransformer(new ClassFileTransformer() {
            @Override public byte[] transform(Module m, ClassLoader l, String name, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
                return redefining == null ? ModCallSites.transform(l, name, pd, bytes) : null;
            }
        });
    }

    /** The class with every enabled swap applied, or null: not from a mod jar, nothing to swap, or the result does not verify. */
    @Guarded(value = "guard", orElse = "null", check = true)
    static byte[] transform(ClassLoader l, String name, ProtectionDomain pd, byte[] bytes) {
        Path jar = name == null ? null : jarOf(pd);
        if (jar == null || !modJar.test(jar)) return null;
        byte[] out = EcsFast.rewrite(bytes, l);
        if (out == null) return null;
        String bad = FastTransform.verifyError(out, l);
        if (bad != null) { Log.say("modCallSites: " + name + " left stock (ecsLookupFast does not verify: " + bad + ")"); return null; }
        if (announced.add(jar.getFileName().toString())) Log.say("modCallSites: rewriting call sites in " + jar.getFileName() + " (first: " + name + ")");
        return out;
    }

    /** The jar a class comes from, or null (no code source, not a file). */
    static Path jarOf(ProtectionDomain pd) {
        var src = pd == null ? null : pd.getCodeSource();
        if (src == null || src.getLocation() == null) return null;   // the JDK's and generated classes, hundreds per start
        try { return Path.of(pd.getCodeSource().getLocation().toURI()); }
        catch (Throwable t) { return null; }
    }

    private static final Path SELF = selfJar();

    private static Path selfJar() {
        try { return Path.of(ModCallSites.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath().normalize(); }
        catch (Throwable t) { return null; }
    }

    /**
     * Yes answers are kept (a jar ZombieBuddy put on the class path stays there). No is kept only for our jar and the game's:
     * with wovenJarMods a mod jar is on the launch class path, and its first classes can load before ZombieBuddy lists it.
     */
    private static final Set<Path> mods = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final Path GAME = gameJar();
    private static volatile int cachedCpSize = -1;
    private static volatile Set<Path> cachedCpMods = Set.of();

    private static Path gameJar() {
        try { return Path.of(Class.forName("zombie.GameWindow", false, ClassLoader.getSystemClassLoader()).getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath().normalize(); }
        catch (Throwable t) { return null; }
    }

    static boolean realModJar(Path jar) {
        Path p = jar.toAbsolutePath().normalize();
        if (mods.contains(p)) return true;
        if (p.equals(SELF) || p.equals(GAME)) return false;
        List<Path> cp = ZbScan.realClasspath();   // ZombieBuddy's own jar first, then the jars it put on the class path
        int sz = cp.size();
        Set<Path> snap;
        if (sz != cachedCpSize) {
            Set<Path> s = java.util.HashSet.newHashSet(Math.max(0, sz - 1));
            for (int i = 1; i < sz; i++) {
                Path q = cp.get(i);
                if (q != null) s.add(q.toAbsolutePath().normalize());
            }
            cachedCpMods = snap = s;
            cachedCpSize = sz;
        } else snap = cachedCpMods;   // read after the size: the set is written first, so it is never the older one
        if (snap.contains(p)) { mods.add(p); return true; }
        return false;
    }
}
