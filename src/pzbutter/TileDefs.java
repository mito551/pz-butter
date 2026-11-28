package pzbutter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * E5 tileDefPreload: once the main menu is up, a boot thread parses the game's tile definition files and the mods' ones into a private
 * IsoSpriteManager (property strings, lookup tables, definitions, the fake jumbo tree, the mod files: the order of IsoWorld.init's block)
 * without binding textures. The menu binds the sprites' textures 4000 a frame; IsoWorld.init asks install() instead of running its block: the
 * rest is bound by name, the sprites move into the world's manager and the block is skipped. Used once per boot, only when the mod list and the
 * language are unchanged; anything else runs the stock block.
 */
public final class TileDefs {
    private TileDefs() {}

    static volatile boolean on;
    static void init() { on = Settings.flag("tileDefPreload"); }

    /** IsoWorld.init's files, in its order: {name under media/tile_definitions, file number}. Checked against the game's bytecode by the tests. */
    static final String[][] FILES = {
        {"newtiledefinitions", "1"}, {"tiledefinitions_erosion", "2"}, {"tiledefinitions_overlays", "4"}, {"tiledefinitions_b42chunkcaching", "5"},
        {"tiledefinitions_noiseworks.patch", "-1"}, {"jumbo_trees_big", "6"}, {"jumbo_trees", "8"}};
    static final int FAKE_JUMBO = 7;

    /** Test seams. */
    static BooleanSupplier mp = () -> BootFast.mp.getAsBoolean();
    static BooleanSupplier debug = () -> zombie.core.Core.debug;
    static Function<String, String> media = p -> zombie.ZomboidFileSystem.instance.getMediaPath(p);

    private static final Object LOCK = new Object();
    static volatile Thread builder;
    static volatile boolean built, failed, used, started;
    static zombie.iso.sprite.IsoSpriteManager priv;
    private static String[] names = new String[0];
    private static zombie.iso.sprite.IsoSprite[] sprites = new zombie.iso.sprite.IsoSprite[0];
    static int cursor;
    static List<String> modIds = List.of();
    static String lang = "";

    /** One mod's tile files, in the order the stock loader walks them: {path, file number}. */
    private record ModFiles(String mod, List<String[]> files) {}
    private static List<ModFiles> modFiles = List.of();

    // ---- start (main thread) ----

    /** GameWindow.enter: collects the mod files on the main thread and starts the build. Once. */
    public static void start() {
        try {
            if (!on || started || failed) return;
            started = true;
            if (mp.getAsBoolean() || debug.getAsBoolean()) { Log.say("tile definitions preload: not used (debug or multiplayer)"); return; }
            for (String k : new String[] {"zombie/iso/IsoWorld", "zombie/iso/sprite/IsoSpriteManager", "zombie/gameStates/MainScreenState"})
                if (!FastTransform.applied.contains("tileDefPreload|" + k)) { Log.say("tile definitions preload: not used (" + k + " was not rewritten)"); return; }
            modIds = new ArrayList<>(zombie.ZomboidFileSystem.instance.getModIDs());
            lang = language();
            modFiles = collectMods(modIds);
            Thread t = new Thread(TileDefs::build, "PZB TileDefs");
            t.setDaemon(true);
            builder = t;
            t.start();
        } catch (Throwable t) {
            failed = true;
            Log.say("tile definitions preload: not used (" + t + ")");
        }
    }

    private static String language() {
        try { return String.valueOf(zombie.core.Translator.getLanguage()); } catch (Throwable t) { return ""; }
    }

    /** ZomboidFileSystem.loadModTileDefs' selection: per mod, each tile def whose file number is new and whose file is in the active file map. */
    private static List<ModFiles> collectMods(List<String> ids) {
        var z = zombie.ZomboidFileSystem.instance;
        List<ModFiles> out = new ArrayList<>();
        for (String id : ids) {
            List<String[]> fs = new ArrayList<>();
            try {
                var mod = zombie.gameStates.ChooseGameInfo.getAvailableModDetails(id);
                if (mod == null) continue;
                for (var td : mod.getTileDefs()) {
                    String key = z.getRelativeFile("media/" + td.name + ".tiles").toLowerCase(Locale.ENGLISH);
                    String real = z.activeFileMap.get(key);
                    fs.add(new String[] {real, "" + td.fileNumber, td.name});   // real == null: the stock loop logs it as missing; resolved again in build()
                }
            } catch (Throwable t) {
                Log.say("tile definitions preload: mod " + id + ": " + t);
            }
            out.add(new ModFiles(id, fs));
        }
        return out;
    }

    // ---- build (boot thread) ----

    /** True on the build thread: the frame pump and the sprite lookups of the stock loaders must not run for it. */
    public static boolean building() { return Thread.currentThread() == builder; }

    static void build() {
        try {
            long t0 = System.nanoTime();
            var w = zombie.iso.IsoWorld.instance;
            var m = new zombie.iso.sprite.IsoSpriteManager();
            priv = m;
            w.getTileImageNames().clear();
            var lk = java.lang.invoke.MethodHandles.privateLookupIn(zombie.iso.IsoWorld.class, java.lang.invoke.MethodHandles.lookup());
            var gen = lk.findVirtual(zombie.iso.IsoWorld.class, "GenerateTilePropertyLookupTables", java.lang.invoke.MethodType.methodType(void.class));
            var jumbo = lk.findVirtual(zombie.iso.IsoWorld.class, "registerFakeJumboTree",
                java.lang.invoke.MethodType.methodType(void.class, zombie.iso.sprite.IsoSpriteManager.class, int.class));
            for (String[] f : FILES) w.LoadTileDefinitionsPropertyStrings(m, media.apply("tile_definitions/" + f[0] + ".tiles"), Integer.parseInt(f[1]));
            gen.invoke(w);
            for (String[] f : FILES) w.LoadTileDefinitions(m, media.apply("tile_definitions/" + f[0] + ".tiles"), Integer.parseInt(f[1]));
            jumbo.invoke(w, m, FAKE_JUMBO);
            Set<Integer> seen = new HashSet<>();
            for (ModFiles mf : modFiles) {
                try {
                    for (String[] f : mf.files()) {
                        int n = Integer.parseInt(f[1]);
                        if (seen.contains(n)) { zombie.debug.DebugType.Mod.error("tiledef file number " + n + " already used"); continue; }
                        if (f[0] == null) { zombie.debug.DebugType.Mod.error("tiledef file \"" + f[2] + "\" needed by " + mf.mod() + " not found"); continue; }
                        w.LoadTileDefinitions(m, f[0], n);
                        seen.add(n);
                    }
                } catch (Throwable t) {
                    zombie.debug.DebugType.General.printException(t, zombie.debug.LogSeverity.Error);
                }
            }
            var es = new ArrayList<Map.Entry<String, zombie.iso.sprite.IsoSprite>>(m.namedMap.entrySet());
            es.removeIf(e -> e.getKey().isEmpty());   // the manager's own empty sprite stays where it is
            String[] ns = new String[es.size()];
            var ss = new zombie.iso.sprite.IsoSprite[es.size()];
            for (int i = 0; i < ns.length; i++) { ns[i] = es.get(i).getKey(); ss[i] = es.get(i).getValue(); }
            names = ns; sprites = ss;
            built = true;
            Log.say("tile definitions preload: " + ns.length + " sprites built in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        } catch (Throwable t) {
            failed = true;
            Log.say("tile definitions preload: build failed: " + t);
        }
    }

    // ---- menu slices (main thread) ----

    static final int SLICE = 4000;

    /** MainScreenState.update: binds the textures of up to 4000 built sprites; nothing while the build runs, after use, or after a failure. */
    public static void bindSome() {
        try {
            if (!built || used || failed) return;
            synchronized (LOCK) {
                if (used) return;
                int end = Math.min(sprites.length, cursor + SLICE);
                for (; cursor < end; cursor++) sprites[cursor].LoadSingleTexture(names[cursor]);
            }
        } catch (Throwable t) {
            failed = true;
            Log.say("tile definitions preload: texture slices stopped: " + t);
        }
    }

    // ---- hooks of the rewritten loaders ----

    /** IsoSpriteManager.AddSprite(String, int): the private manager's sprites get no texture yet. */
    public static zombie.core.textures.Texture loadTexture(zombie.iso.sprite.IsoSprite s, String name, zombie.iso.sprite.IsoSpriteManager mgr) {
        return mgr == priv && mgr != null && building() ? null : s.LoadSingleTexture(name);
    }

    /** IsoWorld.LoadTileDefinitionsPropertyStrings' frame pump: not for the build thread. */
    public static void frameReady(zombie.core.Core c) {
        if (!building()) c.DoFrameReady();
    }

    /** IsoWorld.setOpenDoorProperties reads the manager's names: the build thread's own. */
    public static zombie.iso.sprite.IsoSpriteManager managerFor(zombie.iso.sprite.IsoSpriteManager stock) {
        return building() && priv != null ? priv : stock;
    }

    // ---- install (loader thread) ----

    /** IsoWorld.init, in place of the tile definition block: true when the world's manager now holds every sprite and the block must be skipped. */
    public static boolean install(zombie.iso.IsoWorld w, zombie.iso.sprite.IsoSpriteManager global) {
        try {
            if (!on || !started || used) return false;
            used = true;
            Thread t = builder;
            if (t == null) return false;
            t.join(120_000);
            if (t.isAlive() || failed || !built) { failed = true; Log.say("tile definitions preload: not used (not ready)"); return false; }
            if (!modIds.equals(new ArrayList<>(zombie.ZomboidFileSystem.instance.getModIDs())) || !lang.equals(language())) {
                Log.say("tile definitions preload: not used (mod list or language changed)");
                return false;
            }
            synchronized (LOCK) {
                for (; cursor < sprites.length; cursor++) sprites[cursor].LoadSingleTexture(names[cursor]);
                var f = zombie.iso.sprite.IsoSprite.class.getDeclaredField("parentManager");
                f.setAccessible(true);
                for (var s : sprites) f.set(s, global);
                for (var o : priv.intMap.valueCollection()) f.set(o, global);
                for (int i = 0; i < names.length; i++) global.namedMap.put(names[i], sprites[i]);
                global.intMap.putAll(priv.intMap);
            }
            Log.say("tile definitions preload: installed " + names.length + " sprites");
            return true;
        } catch (Throwable t) {
            failed = true;
            Log.say("tile definitions preload: not used (" + t + ")");
            return false;
        }
    }
}
