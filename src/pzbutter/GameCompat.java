package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import se.krka.kahlua.vm.Prototype;

/**
 * C-320: the few game members that differ between 42.21, 42.22 and 42.23, in one place, so the rest of the code does not care which jar it runs on.
 * Each answer is found once by name; a member that is missing in both versions makes the answer the neutral one (and a test says which).
 */
public final class GameCompat {
    private GameCompat() {}

    private static final MethodHandles.Lookup L = MethodHandles.lookup();

    /** PerformanceSettings.fboRenderChunk: a field in 42.22 (on by default), removed in 42.23 where the render-chunk path is always on. */
    private static final VarHandle FBO = staticField("zombie.core.PerformanceSettings", "fboRenderChunk", boolean.class);

    public static boolean fboRenderChunk() {
        return FBO == null || (boolean) FBO.get();
    }

    /**
     * 42.23 sends every mod's file calls (getFileWriter/Reader/Input/Output) through {@code zombie.Lua.ModStorage}: a per-mod folder, name
     * checks, forbidden extensions, the legacy-folder fallback. A patch that works out the file's place itself (luaFileWriteThrottle) would
     * write to the wrong folder there, so it stays off on a game that has the class.
     */
    public static boolean hasModStorage() {
        return MOD_STORAGE;
    }

    private static final boolean MOD_STORAGE = classPresent("zombie.Lua.ModStorage");

    private static boolean classPresent(String name) {
        try { Class.forName(name, false, ClassLoader.getSystemClassLoader()); return true; }
        catch (Throwable t) { return false; }
    }

    /** Core.gameSaveWorld: a public field in 42.22, a private field behind gameSaveWorld() in 42.23. */
    private static final MethodHandle SAVE_WORLD = findSaveWorld();

    public static String saveWorld() {
        try { return (String) SAVE_WORLD.invokeExact(); }
        catch (Throwable t) { return null; }
    }

    /** What 42.22's static Core.gameMode held: the mode's name ("Sandbox"), which is also its save folder's. 42.23 only (ModPorts asks there). */
    public static String gameMode() {
        var mode = zombie.core.Core.getInstance().getGameMode();
        return mode == null ? null : mode.toString();
    }

    private static MethodHandle findSaveWorld() {
        try {
            Class<?> core = Class.forName("zombie.core.Core");
            try { return L.findStatic(core, "gameSaveWorld", MethodType.methodType(String.class)); }
            catch (NoSuchMethodException | IllegalAccessException noGetter) {
                return L.findStaticGetter(core, "gameSaveWorld", String.class);
            }
        } catch (ReflectiveOperationException e) {
            return MethodHandles.constant(String.class, null);
        }
    }

    /** IsoGameCharacter.setGodMod(boolean, boolean) in 42.22, setGodMod(boolean) in 42.23. */
    private static final MethodHandle GOD = god();

    public static void godMode(zombie.characters.IsoGameCharacter c, boolean on) {
        try { GOD.invoke(c, on); }
        catch (Throwable t) { Log.say("godMode: " + t); }
    }

    private static MethodHandle god() {
        try {
            Class<?> c = zombie.characters.IsoGameCharacter.class;
            try { return L.findVirtual(c, "setGodMod", MethodType.methodType(void.class, boolean.class)); }
            catch (NoSuchMethodException one) {
                MethodHandle two = L.findVirtual(c, "setGodMod", MethodType.methodType(void.class, boolean.class, boolean.class));
                return MethodHandles.insertArguments(two, 2, true);
            }
        } catch (ReflectiveOperationException e) {
            return MethodHandles.dropArguments(MethodHandles.empty(MethodType.methodType(void.class)), 0, zombie.characters.IsoGameCharacter.class, boolean.class);
        }
    }

    /** What 42.22's IsoPlayer.getPlayers() returned (gone in 42.23): a fresh list of the local player slots, empty ones as null. */
    public static java.util.ArrayList<zombie.characters.IsoPlayer> players() {
        return new java.util.ArrayList<>(java.util.Arrays.asList(zombie.characters.IsoPlayer.players));
    }

    /** The chunk's full file name (what ChunkOrigin.filename() holds in 42.23, Prototype.filename in 42.22), or null. */
    public static String fullName(Prototype p) {
        return p == null ? null : HAS_ORIGIN ? WithOrigin.fullName(p) : (String) read(FULL_NAME, p);
    }

    /** The short file name, or null. */
    public static String shortName(Prototype p) {
        return p == null ? null : HAS_ORIGIN ? WithOrigin.shortName(p) : (String) read(SHORT_NAME, p);
    }

    /** The id of the mod the chunk came from; null for the game's own files and always before 42.23. */
    public static String modId(Prototype p) {
        return p == null || !HAS_ORIGIN ? null : WithOrigin.modId(p);
    }

    /** ChunkOrigin came with 42.23. Only {@link WithOrigin} names it, and that class is not loaded on an older game. */
    static final boolean HAS_ORIGIN = classPresent("se.krka.kahlua.vm.ChunkOrigin");

    private static final class WithOrigin {
        static String fullName(Prototype p) { return p.origin == null ? null : p.origin.filename(); }
        static String shortName(Prototype p) { return p.origin == null ? null : p.origin.file(); }
        static String modId(Prototype p) { return p.origin == null ? null : p.origin.modId(); }

        static Prototype compile(java.io.Reader r, String name, String src, Object origin) throws java.io.IOException {
            return org.luaj.kahluafork.compiler.LexState.compile(r.read(), r, name, src, origin == null ? se.krka.kahlua.vm.ChunkOrigin.NONE : (se.krka.kahlua.vm.ChunkOrigin) origin);
        }

        static void stamp(Prototype p, Object origin) {
            if (origin == null) return;
            p.origin = (se.krka.kahlua.vm.ChunkOrigin) origin;
            if (p.prototypes != null) for (Prototype q : p.prototypes) stamp(q, origin);
        }
    }

    // before 42.23: the two names are fields of the prototype, filled from two statics of the compiler that the game sets for each load
    private static final VarHandle FULL_NAME = HAS_ORIGIN ? null : field(Prototype.class, "filename", String.class), SHORT_NAME = HAS_ORIGIN ? null : field(Prototype.class, "file", String.class);
    private static final String FUNC = "org.luaj.kahluafork.compiler.FuncState";
    private static final VarHandle LOADING_FULL = HAS_ORIGIN ? null : staticField(FUNC, "currentfullFile", String.class), LOADING_SHORT = HAS_ORIGIN ? null : staticField(FUNC, "currentFile", String.class);
    private static final MethodHandle COMPILE = HAS_ORIGIN ? null : oldCompile();

    private static Object read(VarHandle h, Prototype p) { return h == null ? null : h.get(p); }

    private static VarHandle field(Class<?> cls, String name, Class<?> type) {
        try { return L.findVarHandle(cls, name, type); }
        catch (ReflectiveOperationException e) { return null; }
    }

    private static MethodHandle oldCompile() {
        try { return L.findStatic(org.luaj.kahluafork.compiler.LexState.class, "compile", MethodType.methodType(Prototype.class, int.class, java.io.Reader.class, String.class, String.class)); }
        catch (ReflectiveOperationException e) { return null; }
    }

    /** LexState.compile as the game calls it: the first character read, the rest streamed. {@code origin}: a ChunkOrigin or null for none; not used before 42.23. */
    static Prototype compile(java.io.Reader r, String name, String src, Object origin) throws java.io.IOException {
        if (HAS_ORIGIN) return WithOrigin.compile(r, name, src, origin);
        try { return (Prototype) COMPILE.invokeExact(r.read(), r, name, src); }
        catch (java.io.IOException | RuntimeException | Error e) { throw e; }
        catch (Throwable t) { throw new IllegalStateException(t); }
    }

    /** Gives a prototype compiled ahead of its load, and all inside it, the file names of the load under way. */
    static void stamp(Prototype p, Object origin) {
        if (p == null) return;
        if (HAS_ORIGIN) { WithOrigin.stamp(p, origin); return; }
        if (LOADING_FULL == null || LOADING_SHORT == null || FULL_NAME == null || SHORT_NAME == null) return;
        String full = (String) LOADING_FULL.get();
        if (full != null) stampNames(p, (String) LOADING_SHORT.get(), full);
    }

    private static void stampNames(Prototype p, String file, String full) {
        SHORT_NAME.set(p, file);
        FULL_NAME.set(p, full);
        if (p.prototypes != null) for (Prototype q : p.prototypes) stampNames(q, file, full);
    }

    /** Full name, else short name, else "?": what the timing logs print. */
    public static String label(Prototype p) {
        String s = fullName(p);
        if (s == null) s = shortName(p);
        return s != null ? s : "?";
    }

    private static VarHandle staticField(String cls, String name, Class<?> type) {
        try { return L.findStaticVarHandle(Class.forName(cls), name, type); }
        catch (ReflectiveOperationException e) { return null; }
    }
}
