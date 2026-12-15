package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import zombie.gameStates.ChooseGameInfo;
import zombie.ZomboidFileSystem;

/**
 * Plan 32 modInfoPrefetch. ChooseGameInfo.readModInfo asks ZomboidFileSystem.getModInfoForDir for one mod folder at a time; each miss builds a
 * ChooseGameInfo.Mod, whose constructor resolves ten canonical paths (File.getCanonicalFile) on the main thread: 12.4 s on a 375-mod list. The
 * constructor writes no static field (it reads Core.getInstance(), ZomboidFileSystem.instance and the file system), so it can run on a small
 * pool. Right after resetDefaultModsForNewRelease (the last step before the game's loadMods) every installed mod folder not yet in
 * ZomboidFileSystem.modDirToMod is built on the pool; the first VERIFY results are rebuilt the stock way on the calling thread and compared
 * field by field. Any difference or failure: nothing is inserted and the game builds them itself.
 */
public final class ModInfoPrefetch {
    private ModInfoPrefetch() {}

    static final Guard guard = new Guard("modInfoPrefetch");
    /** Results rebuilt the stock way and compared (Lugli parity: 1 folder instead of 8 saves ~0.2 s on 375+ mods). */
    static final int VERIFY = 1;

    /** Pool width: cores - 1, at most 8, at least 2. */
    static int width(int cores) { return Math.max(2, Math.min(8, cores - 1)); }

    static final class Mismatch extends RuntimeException {
        Mismatch(String m) { super(m, null, false, false); }
    }

    /**
     * Builds every directory of {@code dirs} that {@code cached} does not know on {@code width} threads, rebuilds the first {@code verify}
     * the stock way here and compares them with {@code same}. Returns dir -> result in input order, or throws (a builder failure surfaces
     * as the cause; a difference as Mismatch). Nothing is returned for a partial run.
     */
    static <M> Map<String, M> prefetch(List<String> dirs, Predicate<String> cached, Function<String, M> build, BiPredicate<M, M> same, int width, int verify) throws Exception {
        List<String> todo = new ArrayList<>(new LinkedHashSet<>(dirs));
        todo.removeIf(cached);
        Map<String, M> out = new LinkedHashMap<>();
        if (todo.isEmpty()) return out;
        ExecutorService pool = Threads.daemonPool(Math.min(width, todo.size()), "PZB ModInfo", Thread.NORM_PRIORITY);
        try {
            List<Future<M>> fs = new ArrayList<>(todo.size());
            for (String d : todo) fs.add(pool.submit(() -> build.apply(d)));
            for (int i = 0; i < todo.size(); i++) out.put(todo.get(i), fs.get(i).get());
        } finally {
            pool.shutdownNow();
        }
        for (int i = 0; i < Math.min(verify, todo.size()); i++) {
            String d = todo.get(i);
            M stock = build.apply(d);
            if (!same.test(out.get(d), stock)) throw new Mismatch("mod folder " + d + " differs from the game's own result");
        }
        return out;
    }

    /** Every field the game reads from a Mod, compared the way two results of the same constructor must agree. */
    static boolean sameMod(ChooseGameInfo.Mod a, ChooseGameInfo.Mod b) {
        return Objects.equals(a.dir, b.dir) && Objects.equals(a.getSource(), b.getSource())
            && Objects.equals(a.commonDir, b.commonDir) && Objects.equals(a.versionDir, b.versionDir)
            && Objects.equals(a.getWorkshopID(), b.getWorkshopID())
            && sameFolder(a.baseFile, b.baseFile) && sameFolder(a.mediaFile, b.mediaFile) && sameFolder(a.actionGroupsFile, b.actionGroupsFile)
            && sameFolder(a.animSetsFile, b.animSetsFile) && sameFolder(a.animsXFile, b.animsXFile);
    }

    /*
     * PZModFolder and PZFolder are typed Object here: ZombieBuddy's patch scan reads every class's method signatures and loads
     * the types they name. A PZFolder loaded that early is retransformed for bootCanonCache's patch inside ZombieBuddy's premain,
     * which loads its nest host ZomboidFileSystem inside the transformation, and ByteBuddy then skips ZombieBuddy's own
     * loadMods patch on it (42.23: no Java mod loads). The fields are read by reflection, resolved once.
     */
    private static java.lang.reflect.Field fCommon, fVersion, fCanon, fLower;

    private static boolean sameFolder(Object a, Object b) {
        try {
            if (fLower == null) {
                Class<?> mf = a.getClass(), pf = mf.getField("common").getType();
                fCommon = mf.getField("common");
                fVersion = mf.getField("version");
                fCanon = pf.getField("canonicalFile");
                fLower = pf.getField("lowercaseUri");   // last: it marks the four as resolved
            }
            return samePz(fCommon.get(a), fCommon.get(b)) && samePz(fVersion.get(a), fVersion.get(b));
        } catch (Throwable t) { return false; }   // not provably the same: the caller then does the full read
    }

    private static boolean samePz(Object a, Object b) throws ReflectiveOperationException {
        return Objects.equals(fCanon.get(a), fCanon.get(b)) && Objects.equals(fLower.get(a), fLower.get(b));
    }

    private static VarHandle mapH;

    /** resetDefaultModsForNewRelease exit (game thread, boot): fills ZomboidFileSystem.modDirToMod ahead of the game. */
    public static void run(Object fsObj) {
        try {
            if (!guard.on) return;
            ZomboidFileSystem fs = (ZomboidFileSystem) fsObj;
            if (mapH == null) mapH = Game.field(ZomboidFileSystem.class, "modDirToMod", Map.class);
            if (mapH == null) { guard.on = false; return; }
            @SuppressWarnings("unchecked") Map<String, ChooseGameInfo.Mod> cache = (Map<String, ChooseGameInfo.Mod>) mapH.get(fs);
            List<String> dirs = new ArrayList<>();
            fs.getAllModFolders(dirs);
            long t0 = System.nanoTime();
            Map<String, ChooseGameInfo.Mod> built = prefetch(dirs, cache::containsKey, ChooseGameInfo.Mod::new, ModInfoPrefetch::sameMod,
                width(Runtime.getRuntime().availableProcessors()), VERIFY);
            for (var e : built.entrySet()) cache.putIfAbsent(e.getKey(), e.getValue());
            Log.say("modInfoPrefetch: " + built.size() + " mods in " + (System.nanoTime() - t0) / 1_000_000 + " ms, verified " + Math.min(VERIFY, built.size()));
        } catch (Throwable t) {
            if (t instanceof Mismatch) guard.on = false; else guard.fail(t);
            Log.say("modInfoPrefetch: left to the game (" + t + ")");
        }
    }
}
