package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Plan 30: boot-wait hooks. bootSampler's marks and listhash dev check; bootDirCache's start, end and getCanonicalFile answer. */
@On(Threads.Kind.ANY)
public final class BootDirPatches {
    private BootDirPatches() {}

    // ---- bootDirCache: start, answer, end ----

    static final Function<String, String> STOCK_MOD_DIR = id -> zombie.ZomboidFileSystem.instance.getModDir(id);
    /** Test seam: the folder of a mod id. */
    static volatile Function<String, String> modDir = STOCK_MOD_DIR;

    /**
     * Starts the walk of every resolved mod root, unless a table is live: it stays for the phase (the game calls loadMods several times
     * in one boot) and ends at the main menu, so the next entry (a mods apply, a download, another save) walks afresh. ZombieBuddy's
     * entry ({@code allResolve == true}) starts one only when every id resolves (it may come before the mod folders are known).
     * Never on a server (client-only row) and never when PZ Butter is not in the list (its Main would exit early and never end the table).
     */
    /** F-026: on native Linux the walk costs about 5 s of boot (the kernel already caches the game's own listing), so none starts. */
    static boolean nativeFs = File.separatorChar == '/';   // Wine and Windows: '\\'. Tests clear it.

    @Guarded("BootDirs.guard")
    public static void startWalk(List<String> ids, boolean allResolve) {
        if (!BootDirs.guard.on || ids == null || Side.server() || !ids.contains("PZButter") || nativeFs) return;
        if (BootDirs.active()) return;   // the game calls loadMods several times in one boot; a phase ends at the main menu (onMainMenu)
        lastIds = List.copyOf(ids);
        List<File> roots = new ArrayList<>();
        for (String id : ids) {
            String d = modDir.apply(id);
            if (d != null) roots.add(new File(d));
        }
        if (roots.isEmpty() || (allResolve && roots.size() < ids.size())) return;
        BootDirs.start(roots, Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)));
        Log.say("bootDirCache: walking " + roots.size() + " of " + ids.size() + " mod folders (" + (allResolve ? "zb" : "game") + " entry)");
    }

    /** The list of the last game loadMods entry: the Lua load walks it afresh. */
    static volatile List<String> lastIds;

    /**
     * LuaManager.LoadDirBase entry: the table ended at the main menu and a world load does not call loadMods again, so walk the last list
     * afresh now. The folder questions of the Lua load are then answered from the disk as it is at this moment.
     */
    public static void onLuaLoad() {
        List<String> ids = lastIds;
        if (ids != null) startWalk(ids, false);
    }

    /** ZomboidFileSystem.getCanonicalFile(File, String) from the table, the game's way; null: take stock. */
    @Guarded(value = "BootDirs.guard", orElse = "null")
    public static File canonical(File dir, String name) {
        if (!BootDirs.guard.on || dir == null || name == null) return null;
        int d = BootDirs.isDir(dir.getAbsolutePath());
        if (d < 0) return null;
        if (d == 0) return new File(dir, name);
        String[] names = BootDirs.list(dir);
        if (names == null) return null;
        for (String n : names) if (n.equalsIgnoreCase(name)) return new File(dir, n);
        return new File(dir, name);
    }

    @Patch(className = "zombie.ZomboidFileSystem", methodName = "loadMods")
    @Uses({"bootSampler", "loadCache"})
    public static class LoadModsStart {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) Object ids) {
            BootSampler.mark("game.loadMods");
            if (ids instanceof List<?> l) {
                @SuppressWarnings("unchecked") List<String> mods = (List<String>) l;
                BootDirPatches.startWalk(mods, false);
            }
        }
    }

    @Patch(className = "zombie.ZomboidFileSystem", methodName = "getCanonicalFile", strictMatch = true)
    @Uses({"loadCache"})
    public static class CanonicalAnswer {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) File dir, @Patch.Argument(1) String name, @Patch.Local("r") File r) {
            r = BootDirPatches.canonical(dir, name);
            return r != null;
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) File ret, @Patch.Local("r") File r) {
            if (r != null) ret = r;
        }
    }

    // ---- marks and the bootSampler dev check ----

    @Patch(className = "zombie.Lua.LuaManager", methodName = "LoadDirBase")
    @Uses({"bootSampler", "loadCache"})
    public static class LuaLoadMark {
        @Patch.OnEnter
        public static void enter() {
            BootSampler.mark("lua.loadDirBase");
            BootDirPatches.luaBegin();
            try { BootDirPatches.onLuaLoad(); } catch (Throwable t) { BootDirs.guard.fail(t); }
        }

        @Patch.OnExit
        public static void exit() { BootDirPatches.luaHash(); }
    }

    /** C-244: every file LuaManager actually runs, in order, while a LoadDirBase is open (the game empties its loadList before LoadDirBase returns). */
    // @dev-begin bootSampler
    @Patch(className = "zombie.Lua.LuaManager", methodName = "RunLuaInternal")
    @Uses({"bootSampler"})
    public static class LuaRunSeen {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) String file) { BootDirPatches.luaSeen(file); }
    }
    // @dev-end

    /** The table ends at the main menu: nothing is answered from an older walk while the user changes mods or joins a server. */
    public static void onMainMenu() {
        BootSampler.mark("menu");
        BootDirs.end("menu");
        try { CanonCache.checkpoint("menu"); } catch (Throwable t) { CanonCache.guard.fail(t); }
        try { pzbutter.VpPatches.Memo.report("menu"); } catch (Throwable ignored) { }
    }

    // ---- bootCanonCache (C-290) ----

    /*
     * PZFolder is typed Object in every signature below. ZombieBuddy's patch scan reads each holder's method signatures
     * (Class.getDeclaredMethods), which loads the game classes they name. A PZFolder loaded that early is retransformed for
     * CanonFolder inside ZombieBuddy's premain, and that retransform loads its nest host ZomboidFileSystem inside the
     * transformation: ByteBuddy does not transform a class loaded there, so ZombieBuddy's own loadMods patch never landed
     * on 42.23 and no Java mod loaded. The four fields are reached by reflection, resolved once.
     */
    private static java.lang.invoke.MethodHandle setAbs, setCanon, setCanonUri, setLowerUri;
    private static java.lang.invoke.MethodHandle getAbs, getCanon, getCanonUri, getLowerUri;

    private static void canonFields(Object p) throws ReflectiveOperationException {
        if (setLowerUri != null) return;
        Class<?> c = p.getClass();
        var lookup = java.lang.invoke.MethodHandles.publicLookup();
        var sFile = java.lang.invoke.MethodType.methodType(void.class, Object.class, File.class);
        var sUri = java.lang.invoke.MethodType.methodType(void.class, Object.class, java.net.URI.class);
        var gFile = java.lang.invoke.MethodType.methodType(File.class, Object.class);
        var gUri = java.lang.invoke.MethodType.methodType(java.net.URI.class, Object.class);
        getAbs = lookup.findGetter(c, "absoluteFile", File.class).asType(gFile);
        getCanon = lookup.findGetter(c, "canonicalFile", File.class).asType(gFile);
        getCanonUri = lookup.findGetter(c, "canonicalUri", java.net.URI.class).asType(gUri);
        getLowerUri = lookup.findGetter(c, "lowercaseUri", java.net.URI.class).asType(gUri);
        setAbs = lookup.findSetter(c, "absoluteFile", File.class).asType(sFile);
        setCanon = lookup.findSetter(c, "canonicalFile", File.class).asType(sFile);
        setCanonUri = lookup.findSetter(c, "canonicalUri", java.net.URI.class).asType(sUri);
        setLowerUri = lookup.findSetter(c, "lowercaseUri", java.net.URI.class).asType(sUri);   // last: marks all resolved
    }

    /** PZFolder.set(File) from the cache: true when the four fields are filled (the game's code is skipped). */
    @Guarded(value = "CanonCache.guard", orElse = "false")
    public static boolean canonFill(Object p, File f) {
        if (!CanonCache.on() || p == null || f == null) return false;
        try {
            CanonCache.ensureLoaded();
            File abs = f.isAbsolute() ? f : f.getAbsoluteFile();
            CanonCache.Entry e = CanonCache.hitEntry(abs.getPath());
            if (e == null) return false;
            java.net.URI canonUri = e.canonUriObj();
            java.net.URI lowerUri = e.lowerUriObj();
            if (setLowerUri == null) canonFields(p);
            setAbs.invokeExact(p, abs);
            setCanon.invokeExact(p, e.canonFile());
            setCanonUri.invokeExact(p, canonUri);
            setLowerUri.invokeExact(p, lowerUri);
            return true;
        } catch (Throwable t) { CanonCache.guard.fail(t); return false; }
    }

    /** After the game's own set(): remember what it computed. */
    @Guarded("CanonCache.guard")
    public static void canonSeen(Object p) {
        if (!CanonCache.on() || p == null) return;
        try {
            if (setLowerUri == null) canonFields(p);
            File abs = (File) getAbs.invokeExact(p), canon = (File) getCanon.invokeExact(p);
            java.net.URI canonUri = (java.net.URI) getCanonUri.invokeExact(p), lowerUri = (java.net.URI) getLowerUri.invokeExact(p);
            if (abs == null || canon == null || canonUri == null || lowerUri == null) return;
            CanonCache.ensureLoaded();
            CanonCache.recordResolved(abs.getPath(), canon, canonUri, lowerUri);
        } catch (Throwable t) { CanonCache.guard.fail(t); }
    }

    @Patch(className = "zombie.ZomboidFileSystem$PZFolder", methodName = "set", strictMatch = true)
    @Uses({"loadCache"})
    public static class CanonFolder {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) File f, @Patch.Local("hit") boolean hit) {
            hit = BootDirPatches.canonFill(self, f);
            return hit;
        }

        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Local("hit") boolean hit) {
            if (!hit) BootDirPatches.canonSeen(self);
        }
    }

    @Patch(className = "zombie.gameStates.MainScreenState", methodName = "enter")
    @Uses({"loadCache", "bootSampler"})
    public static class MainMenu {
        @Patch.OnEnter
        public static void enter() {
            try { BootDirPatches.onMainMenu(); } catch (Throwable t) { BootDirs.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.gameStates.IngameState", methodName = "enter")
    @Uses({"bootSampler", "loadCache"})   // the two reports only read counters
    public static class WorldEnter {
        @Patch.OnEnter
        public static void enter() {
            try {
                BootSampler.mark("world.enter");
                ZbScan.report();
                ZbsKeys.report();
                BootDirs.end("world");
                CanonCache.checkpoint("world");
            } catch (Throwable t) { BootDirs.guard.fail(t); }
        }
    }

    // @dev-begin bootSampler
    @Patch(className = "zombie.ZomboidFileSystem", methodName = "loadMod")
    @Uses({"bootSampler"})
    public static class LoadModHash {
        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Argument(0) String id) { BootDirPatches.listHash(self, id); }
    }
    // @dev-end

    private static final java.util.Set<String> hashedEntries = new java.util.HashSet<>();

    /**
     * Dev check: sha256 of the file-map entries this mod added (sorted), one log line per mod. Only with bootSampler on. C-244: the game
     * clears loadList at the start and the end of loadMod, so the old loadList hash was always n=0 (R-297 2026-12-17, vacuous parity);
     * activeFileMap is where loadMod puts the files a mod adds.
     */
    public static void listHash(Object self, String id) {
        try {
            if (!BootSampler.guard.on) return;
            java.util.Map<?, ?> map = ((zombie.ZomboidFileSystem) self).activeFileMap;
            var fresh = new ArrayList<String>();
            for (var e : map.entrySet()) {
                String k = e.getKey() + "=" + e.getValue();
                if (hashedEntries.add(k)) fresh.add(k);
            }
            java.util.Collections.sort(fresh);
            Log.say("listhash " + id + " " + sha(fresh) + " n=" + fresh.size());
        } catch (Throwable t) { BootSampler.guard.fail(t); }
    }

    private static final List<String> luaRan = new ArrayList<>();
    private static final java.util.ArrayDeque<Integer> luaStarts = new java.util.ArrayDeque<>();

    /** LoadDirBase entry (all three overloads nest): remember where this call's files start. */
    public static void luaBegin() {
        try {
            if (!BootSampler.guard.on) return;
            synchronized (luaRan) { luaStarts.push(luaRan.size()); }
        } catch (Throwable t) { BootSampler.guard.fail(t); }
    }

    public static void luaSeen(String file) {
        try {
            if (!BootSampler.guard.on) return;
            synchronized (luaRan) { if (!luaStarts.isEmpty()) luaRan.add(String.valueOf(file)); }
        } catch (Throwable t) { BootSampler.guard.fail(t); }
    }

    /** Dev check: sha256 and count of the Lua files this LoadDirBase call ran, in order (C-244: LuaManager.loadList is empty by then). Only with bootSampler on. */
    public static void luaHash() {
        try {
            if (!BootSampler.guard.on) return;
            synchronized (luaRan) {
                if (luaStarts.isEmpty()) return;
                int from = luaStarts.pop();
                List<String> mine = luaRan.subList(Math.min(from, luaRan.size()), luaRan.size());
                Log.say("luahash " + sha(mine) + " n=" + mine.size());
                if (luaStarts.isEmpty()) luaRan.clear();
            }
        } catch (Throwable t) { BootSampler.guard.fail(t); }
    }

    static String sha(List<?> list) throws Exception {
        var md = java.security.MessageDigest.getInstance("SHA-256");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) md.update((byte) '\n');
            md.update(String.valueOf(list.get(i)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return java.util.HexFormat.of().formatHex(md.digest());
    }
}
