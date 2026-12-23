package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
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
 * IsoSpriteManager (property strings of the game and the mods, the game's own extra values, lookup tables, definitions, the fake jumbo tree,
 * the mods' definitions: the steps of IsoWorld.init's block in its order)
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
    static BooleanSupplier mp = () -> IntroSkip.mp.getAsBoolean();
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
    record ModFiles(String mod, List<String[]> files) {}
    static List<ModFiles> modFiles = List.of();   // a test sets it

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
            Thread t = Threads.daemon(TileDefs::build, "PZB TileDefs");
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
            var lk = Game.lookup(zombie.iso.IsoWorld.class);
            var gen = lk.findVirtual(zombie.iso.IsoWorld.class, "GenerateTilePropertyLookupTables", java.lang.invoke.MethodType.methodType(void.class));
            var custom = lk.findVirtual(zombie.iso.IsoWorld.class, "SetCustomPropertyValues", java.lang.invoke.MethodType.methodType(void.class));
            var jumbo = lk.findVirtual(zombie.iso.IsoWorld.class, "registerFakeJumboTree",
                java.lang.invoke.MethodType.methodType(void.class, zombie.iso.sprite.IsoSpriteManager.class, int.class));
            for (String[] f : FILES) w.LoadTileDefinitionsPropertyStrings(m, media.apply("tile_definitions/" + f[0] + ".tiles"), Integer.parseInt(f[1]));
            eachModFile((f, n) -> w.LoadTileDefinitionsPropertyStrings(m, f, n));   // a value that is not in the tables becomes the property's first value
            custom.invoke(w);
            gen.invoke(w);
            for (String[] f : FILES) w.LoadTileDefinitions(m, media.apply("tile_definitions/" + f[0] + ".tiles"), Integer.parseInt(f[1]));
            jumbo.invoke(w, m, FAKE_JUMBO);
            eachModFile((f, n) -> w.LoadTileDefinitions(m, f, n));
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

    /** The walk of ZomboidFileSystem.loadModTileDefPropertyStrings and loadModTileDefs over the files collected at the start. */
    private static void eachModFile(java.util.function.ObjIntConsumer<String> load) {
        Set<Integer> seen = new HashSet<>();
        for (ModFiles mf : modFiles) {
            try {
                for (String[] f : mf.files()) {
                    int n = Integer.parseInt(f[1]);
                    if (seen.contains(n)) { zombie.debug.DebugType.Mod.error("tiledef fileNumber " + n + " used by more than one mod"); continue; }
                    if (f[0] == null) { zombie.debug.DebugType.Mod.error("tiledef file \"" + f[2] + "\" needed by " + mf.mod() + " not found"); continue; }
                    load.accept(f[0], n);
                    seen.add(n);
                }
            } catch (Throwable t) {
                zombie.debug.DebugType.General.printException(t, zombie.debug.LogSeverity.Error);
            }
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

    static final String SPRITEMGR = "zombie/iso/sprite/IsoSpriteManager";

    /**
     * E5 tileDefPreload (1/4), IsoWorld: init asks TileDefs.install right after it takes the world's sprite manager (the astore_3 after
     * getstatic IsoSpriteManager.instance that follows the Dispose) and jumps over the stock block to the point after loadModTileDefs;
     * LoadTileDefinitionsPropertyStrings' DoFrameReady goes through TileDefs.frameReady; setOpenDoorProperties reads TileDefs.managerFor(instance).
     */
    static byte[] tileWorld(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.ISOWORLD)) return pzbutter.Miss.because("TileDefs.tileWorld: !m.thisClass().asInternalName().equals(Rewrites.ISOWORLD)");
        ClassDesc td = ClassDesc.of("pzbutter.TileDefs"), world = ClassDesc.of("zombie.iso.IsoWorld"), mgr = ClassDesc.of("zombie.iso.sprite.IsoSpriteManager"), core = ClassDesc.of("zombie.core.Core");
        int[] seen = {0, 0, 0, 0};
        java.lang.classfile.CodeTransform init = new java.lang.classfile.CodeTransform() {
            boolean afterInstance;
            java.lang.classfile.Label skip;
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.PseudoInstruction) { cb.with(e); return; }
                boolean was = afterInstance;
                afterInstance = e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC
                    && f.name().equalsString("instance") && f.owner().asInternalName().equals(SPRITEMGR);
                cb.with(e);
                if (was && skip == null && e instanceof java.lang.classfile.instruction.StoreInstruction s && s.slot() == 3 && s.typeKind() == java.lang.classfile.TypeKind.REFERENCE) {
                    skip = cb.newLabel(); seen[0]++;
                    cb.aload(0).aload(3).invokestatic(td, "install", MethodTypeDesc.of(ConstantDescs.CD_boolean, world, mgr)).ifne(skip);
                }
                if (skip != null && e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("loadModTileDefs")) { cb.labelBinding(skip); seen[1]++; }
            }
        };
        java.lang.classfile.CodeTransform pump = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("DoFrameReady") && i.owner().asInternalName().equals("zombie/core/Core")) {
                    cb.invokestatic(td, "frameReady", MethodTypeDesc.of(ConstantDescs.CD_void, core)); seen[2]++; return;
                }
                cb.with(e);
            }
        };
        java.lang.classfile.CodeTransform door = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETSTATIC && f.name().equalsString("instance")
                        && f.owner().asInternalName().equals(SPRITEMGR)) { cb.invokestatic(td, "managerFor", MethodTypeDesc.of(mgr, mgr)); seen[3]++; }
            }
        };
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue();
                java.lang.classfile.CodeTransform c = n.equals("init") && mm.methodType().stringValue().equals("()V") ? init
                    : n.equals("LoadTileDefinitionsPropertyStrings") ? pump : n.equals("setOpenDoorProperties") ? door : null;
                if (c != null) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(c)); return; }
            }
            cb.with(e);
        };
        try {
            byte[] out = FastTransform.classFile(loader).transformClass(m, body);
            return seen[0] == 1 && seen[1] == 1 && seen[2] == 1 && seen[3] == 1 ? out : null;
        } catch (RuntimeException ex) {
            return pzbutter.Miss.because("TileDefs.tileWorld: catch (RuntimeException ex)");
        }
    }

    /** E5 (2/4), IsoSpriteManager.AddSprite(String, int): the LoadSingleTexture call becomes TileDefs.loadTexture(sprite, name, this). */
    static byte[] tileSprites(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(SPRITEMGR)) return pzbutter.Miss.because("TileDefs.tileSprites: !m.thisClass().asInternalName().equals(SPRITEMGR)");
        ClassDesc td = ClassDesc.of("pzbutter.TileDefs"), sprite = ClassDesc.of("zombie.iso.sprite.IsoSprite"), mgr = ClassDesc.of("zombie.iso.sprite.IsoSpriteManager"),
            tex = ClassDesc.of("zombie.core.textures.Texture");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("LoadSingleTexture") && i.owner().asInternalName().equals("zombie/iso/sprite/IsoSprite")) {
                    cb.aload(0).invokestatic(td, "loadTexture", MethodTypeDesc.of(tex, sprite, ConstantDescs.CD_String, mgr)); seen[0]++; return;
                }
                cb.with(e);
            }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("AddSprite") && x.methodType().equalsString("(Ljava/lang/String;I)Lzombie/iso/sprite/IsoSprite;"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** E5 (3/4), MainScreenState.update starts with TileDefs.bindSome. */
    static byte[] tileMenu(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.MAINSCREEN)) return pzbutter.Miss.because("TileDefs.tileMenu: !m.thisClass().asInternalName().equals(Rewrites.MAINSCREEN)");
        ClassDesc td = ClassDesc.of("pzbutter.TileDefs");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(td, "bindSome", MethodTypeDesc.of(ConstantDescs.CD_void)); seen[0]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("update") && x.methodType().stringValue().startsWith("()"), ct));
        return seen[0] == 1 ? out : null;
    }

    /** E5 (4/4), GameWindow.enter starts with TileDefs.start. */
    static byte[] tileStart(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(Rewrites.GW)) return pzbutter.Miss.because("TileDefs.tileStart: !m.thisClass().asInternalName().equals(Rewrites.GW)");
        ClassDesc td = ClassDesc.of("pzbutter.TileDefs");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { cb.invokestatic(td, "start", MethodTypeDesc.of(ConstantDescs.CD_void)); seen[0]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("enter") && x.methodType().equalsString("()V"), ct));
        return seen[0] == 1 ? out : null;
    }
}
