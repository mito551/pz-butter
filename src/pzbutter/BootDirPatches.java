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
    public static void startWalk(List<String> ids, boolean allResolve) {
        try {
            if (!BootDirs.guard.on || ids == null || Side.server() || !ids.contains("PZButter")) return;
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
        } catch (Throwable t) { BootDirs.guard.fail(t); }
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
    public static File canonical(File dir, String name) {
        try {
            if (!BootDirs.guard.on || dir == null || name == null) return null;
            int d = BootDirs.isDir(dir.getAbsolutePath());
            if (d < 0) return null;
            if (d == 0) return new File(dir, name);
            String[] names = BootDirs.list(dir);
            if (names == null) return null;
            for (String n : names) if (n.equalsIgnoreCase(name)) return new File(dir, n);
            return new File(dir, name);
        } catch (Throwable t) { BootDirs.guard.fail(t); return null; }
    }

    @Patch(className = "zombie.ZomboidFileSystem", methodName = "loadMods")
    @Uses({"bootSampler", "bootDirCache"})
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
    @Uses({"bootDirCache"})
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
    @Uses({"bootSampler", "bootDirCache"})
    public static class LuaLoadMark {
        @Patch.OnEnter
        public static void enter() {
            BootSampler.mark("lua.loadDirBase");
            try { BootDirPatches.onLuaLoad(); } catch (Throwable t) { BootDirs.guard.fail(t); }
        }

        @Patch.OnExit
        public static void exit() { BootDirPatches.luaHash(); }
    }

    /** The table ends at the main menu: nothing is answered from an older walk while the user changes mods or joins a server. */
    public static void onMainMenu() { BootDirs.end("menu"); }

    @Patch(className = "zombie.gameStates.MainScreenState", methodName = "enter")
    @Uses({"bootDirCache"})
    public static class MainMenu {
        @Patch.OnEnter
        public static void enter() {
            try { BootDirPatches.onMainMenu(); } catch (Throwable t) { BootDirs.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.gameStates.IngameState", methodName = "enter")
    @Uses({"bootSampler", "bootDirCache"})   // the two reports only read counters
    public static class WorldEnter {
        @Patch.OnEnter
        public static void enter() {
            try {
                BootSampler.mark("world.enter");
                ZbScan.report();
                ZbsKeys.report();
                BootDirs.end("world");
            } catch (Throwable t) { BootDirs.guard.fail(t); }
        }
    }

    @Patch(className = "zombie.ZomboidFileSystem", methodName = "loadMod")
    @Uses({"bootSampler"})
    public static class LoadModHash {
        @Patch.OnExit
        public static void exit(@Patch.This Object self, @Patch.Argument(0) String id) { BootDirPatches.listHash(self, id); }
    }

    private static Field loadListField;
    private static int hashedUpTo;

    /** Dev check: sha256 of the loadList entries this mod added (list order), one log line per mod. Only with bootSampler on. */
    public static void listHash(Object self, String id) {
        try {
            if (!BootSampler.guard.on) return;
            if (loadListField == null) { loadListField = self.getClass().getDeclaredField("loadList"); loadListField.setAccessible(true); }
            List<?> list = (List<?>) loadListField.get(self);
            if (list == null) return;
            if (list.size() < hashedUpTo) hashedUpTo = 0;   // ponytail: assumes the list only grows during boot; a reset hashes from 0
            Log.say("listhash " + id + " " + sha(list.subList(hashedUpTo, list.size())));
            hashedUpTo = list.size();
        } catch (Throwable t) { BootSampler.guard.fail(t); }
    }

    /** Dev check: sha256 of LuaManager.loadList at LoadDirBase exit. Only with bootSampler on. */
    public static void luaHash() {
        try {
            if (!BootSampler.guard.on || zombie.Lua.LuaManager.loadList == null) return;
            Log.say("luahash " + sha(zombie.Lua.LuaManager.loadList));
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
