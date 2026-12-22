package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

import java.io.File;
import java.lang.reflect.Field;
import java.net.URI;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * modScanWalk (mod scanning, Plan 11b). Inside {@code ZomboidFileSystem.loadMod(id)} only: {@code searchFolders(File)} is answered
 * from one directory walk of the whole root (no per-entry OS stat on top of the walk, no per-folder yield/frame pump) and
 * {@code getRelativeFile(URI, String)} for the walked elements is answered from a map built in the same pass, each entry computed
 * with the game's own URI arithmetic so the strings are identical. The list, order and strings must match stock exactly; any odd
 * root (a link or junction, a {@code %} or non-ASCII name, a {@code .}/{@code ..} segment, a trailing {@code .} or space, an
 * unreadable folder) is handed back to the game's code whole.
 */
@On(Threads.Kind.ANY)
public final class ModScanPatches {
    private ModScanPatches() {}

    public static final Guard guard = new Guard("modScanWalk");

    @Guarded("guard")
    static void init() {
        guard.arm();
        floorGuard.arm();
        ModInfoPrefetch.guard.arm();
        BootDirs.guard.arm();
        CanonCache.guard.arm();
        WineList.guard.arm();
    }

    // ---- loadMod window ----

    static volatile boolean loadModActive;
    static volatile URI activeBase;
    static volatile Map<String, String> relMap;

    public static void loadModEnter() {
        if (guard.on) loadModActive = true;
    }

    public static void loadModExit() {
        loadModActive = false;
        activeBase = null;
        relMap = null;
    }

    // ---- advice faces ----

    /** Whether ZombieBuddy hides any listed path or a folder between it and {@code dir}: such a list is the game's to build. */
    static boolean hidesAny(File dir, List<String> els) {
        if (!me.zed_0xff.zombie_buddy.DirHider.isEnabled()) return false;
        var seen = new java.util.HashSet<String>();
        for (String el : els)
            for (File f = new File(el); f != null && f.getPath().length() > dir.getPath().length() && seen.add(f.getPath()); f = f.getParentFile())   // below dir only; listed paths may differ from it in case
                if (me.zed_0xff.zombie_buddy.DirHider.shouldHide(f)) return true;
        return false;
    }

    /** True when the walk answered the whole root; false sends stock in. Other calls stay stock: the window is loadMod only. */
    public static boolean searchFolders(Object self, File dir) {
        if (dir == null) return false;
        boolean window = loadModActive;
        if (!window && !BootDirs.guard.on) return false;
        List<String> els = null;
        if (BootDirs.guard.on) {
            try { els = tableList(dir); } catch (Throwable t) { BootDirs.guard.fail(t); }   // the default-on row trips its own guard
        }
        if (els == null && window) els = walkList(dir);   // outside the loadMod window only the table answers
        if (els == null || hidesAny(dir, els)) return false;
        if (window) {
            URI base = toUri(dir.getPath().toLowerCase(Locale.ENGLISH));
            relMap = buildRels(els, base);
            activeBase = base;
        }
        return append(self, els);
    }

    /** The walked answer for getRelativeFile(URI, String); null sends stock in (also every out-of-window or foreign-URI caller). */
    public static String relFor(URI uri, String s) {
        if (uri == null || s == null) return null;
        if (loadModActive && uri.equals(activeBase) && relMap != null) {
            String r = relMap.get(s);
            if (r != null) return r;
        }
        if (!BootDirs.guard.on) return null;
        try {
            String u = BootDirs.uri(new File(s).getAbsolutePath().toLowerCase(Locale.ENGLISH));   // the game's File.toURI of the lowercased path
            return u == null ? null : relOf(uri, URI.create(u), s);
        } catch (Throwable t) { BootDirs.guard.fail(t); return null; }
    }

    // ---- the walk ----

    private static final class Abort extends RuntimeException {
        private Abort() {}
        private static final Abort INSTANCE = new Abort();
        @Override public synchronized Throwable fillInStackTrace() { return this; }
    }

    /** The elements searchFolders would add, stock-ordered; null when the root holds anything stock-only-safe (fallback to game code). */
    static List<String> walkList(File root) {
        List<String> out = new ArrayList<>();
        try {
            Files.walkFileTree(root.toPath(),
                new SimpleFileVisitor<>() {
                    @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                        if (attrs == null || attrs.isSymbolicLink() || !attrs.isDirectory() || !okName(dir.getFileName())) throw Abort.INSTANCE;
                        String el = norm(dir.toFile().getAbsolutePath());
                        if (el.contains("media/maps/")) out.add(el);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        if (attrs == null || attrs.isSymbolicLink() || !attrs.isRegularFile() || !okName(file.getFileName())) throw Abort.INSTANCE;
                        out.add(norm(file.toFile().getAbsolutePath()));
                        return FileVisitResult.CONTINUE;
                    }

                    @Override public FileVisitResult visitFileFailed(Path file, java.io.IOException exc) { throw Abort.INSTANCE; }
                });
            return out;
        } catch (Abort e) {
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The same list from the BootDirs table (pre-order, stream order); null when any node is not answered by it. */
    static List<String> tableList(File root) {
        List<String> out = new ArrayList<>();
        return tableRec(root, out) ? out : null;
    }

    private static boolean tableRec(File file, List<String> out) {
        String abs = file.getAbsolutePath();
        int d = BootDirs.isDir(abs);
        if (d < 0) return false;
        if (d == 0) { out.add(norm(abs)); return true; }
        String el = norm(abs);
        if (el.contains("media/maps/")) out.add(el);
        String[] names = BootDirs.list(file);
        if (names == null) return false;
        for (String name : names) if (!tableRec(new File(abs + File.separator + name), out)) return false;
        return true;
    }

    /** {@code new File(path).toURI()}, from the table when it knows the path (same string), else the OS. */
    static URI toUri(String path) {
        String u = BootDirs.guard.on ? BootDirs.uri(new File(path).getAbsolutePath()) : null;
        return u != null ? URI.create(u) : new File(path).toURI();
    }

    static String norm(String abs) {
        return abs.replace("\\", "/").replace("./", "");
    }

    /** ASCII, no . / .. segment, no trailing . or space, no % (links are caught by the walk attrs). */
    static boolean okName(Path name) {
        if (name == null) return false;
        String n = name.toString();
        if (n.equals(".") || n.equals("..") || n.contains("%") || n.endsWith(".") || n.endsWith(" ")) return false;
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c < 32 || c > 126) return false;
        }
        return true;
    }

    // ---- rel arithmetic, byte-for-byte the game's getRelativeFile(URI, String) ----

    static String relCalc(URI base, String s) {
        return relOf(base, toUri(new File(s).getAbsolutePath().toLowerCase(Locale.ENGLISH)), s);
    }

    static String relOf(URI base, URI child, String s) {
        URI rel = base.relativize(child);
        if (rel.equals(child)) return s;
        String path = rel.getPath();
        if (s.endsWith("/") && !path.endsWith("/")) path = path + "/";
        return path;
    }

    static Map<String, String> buildRels(List<String> els, URI base) {
        Map<String, String> map = new LinkedHashMap<>();
        for (String el : els) map.put(el, relCalc(base, el));
        return map;
    }

    // ---- loadList append ----

    private static Field loadListField;

    static boolean append(Object self, List<String> els) {
        try {
            if (loadListField == null) {
                loadListField = self.getClass().getDeclaredField("loadList");
                loadListField.setAccessible(true);
            }
            List<?> list = (List<?>) loadListField.get(self);
            if (list == null) return false;
            @SuppressWarnings("unchecked") List<String> l = (List<String>) list;
            l.addAll(els);
            return true;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    // ---- holders ----

    @Patch(className = "zombie.ZomboidFileSystem", methodName = "loadMod")
    @Uses({"loadParallel"})
    public static class ModScan {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self, @Patch.Argument(0) String modId) {
            ModScanPatches.loadModEnter();
            ModReadAhead.warmMod(self, modId);   // not only from searchFolders: another mod's skipping patch there swallows ours
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { ModScanPatches.loadModExit(); }
    }

    @Patch(className = "zombie.ZomboidFileSystem", methodName = "searchFolders")
    @Uses({"loadParallel", "loadCache"})
    public static class WalkFolders {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self, @Patch.Argument(0) File dir) {
            ModReadAhead.warm(dir);
            if (!ModScanPatches.guard.on && !BootDirs.guard.on) return false;
            try {
                return ModScanPatches.searchFolders(self, dir);
            } catch (Throwable t) {
                ModScanPatches.guard.fail(t);
                return false;
            }
        }
    }

    @Patch(className = "zombie.ZomboidFileSystem", methodName = "getRelativeFile", strictMatch = true)
    @Uses({"loadParallel", "loadCache"})
    public static class RelAnswer {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) URI uri, @Patch.Argument(1) String s, @Patch.Local("r") String r) {
            if (!ModScanPatches.guard.on && !BootDirs.guard.on) return false;
            try {
                r = ModScanPatches.relFor(uri, s);
                return r != null;
            } catch (Throwable t) {
                ModScanPatches.guard.fail(t);
                return false;
            }
        }

        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) String ret, @Patch.Local("r") String r) {
            if (r != null) ret = r;
        }
    }

    // ---- modFloorPackCompress: mod ".floor" packs keep the texture-compression bit ----

    /**
     * modFloorPackCompress (SPEC 1036, extends texCompress). The mod parse (@code ChooseGameInfo.readModInfoAux)
     * clears flags bit 4 (texture compression) for every pack named {@code *.floor}, so HD mod floor packs upload
     * uncompressed. With the player's option on, set the bit again for mod floor packs only; {@code texCompress}'s
     * {@code wouldCompressPack} then BC3-encodes them (never BC1: soft-alpha texels). Vanilla floors never pass
     * {@code addPack} (verified: the {@code .floor} string and {@code addPack} exist only in the mod parse).
     */
    public static final Guard floorGuard = new Guard("modFloorPackCompress");

    /** The decision: this pack line is a mod floor pack and needs its compression bit set. */
    @Guarded(value = "floorGuard", orElse = "false", check = true)
    public static boolean floorSet(String name, int flags) {
        return zombie.core.textures.TextureID.useCompressionOption
                && name != null && name.endsWith(".floor")
                && (flags & 4) == 0;
    }

    @Patch(className = "zombie.gameStates.ChooseGameInfo$Mod", methodName = "addPack")
    @Uses({"loadParallel"})
    public static class FloorPack {
        @Patch.OnEnter
        public static void enter(@Patch.Argument(0) String name, @Patch.Argument(value = 1, readOnly = false) int flags) {
            try {
                if (ModScanPatches.floorSet(name, flags)) flags |= 4;
            } catch (Throwable t) {
                ModScanPatches.floorGuard.fail(t);
            }
        }
    }

    /** modInfoPrefetch: the last step before the game's loadMods; every mod folder's Mod is built on a pool first. */
    @Patch(className = "zombie.ZomboidFileSystem", methodName = "resetDefaultModsForNewRelease")
    @Uses({"loadParallel"})
    public static class ModInfoStart {
        @Patch.OnExit
        public static void exit(@Patch.This Object self) { ModInfoPrefetch.run(self); }
    }
}
