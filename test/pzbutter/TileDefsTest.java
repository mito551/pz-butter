package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeModel;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.List;

final class TileDefsTest {
    private TileDefsTest() {}

    static void run() throws Exception {
        filesMatchBytecode();
        stepsMatchBytecode();
        rewrites();
        inertCases();
        buildInstallSameSprites();
        sameFileOfTwoMods();
    }

    /** Horse Mod and its Viewpoint patch both name HorseMod 2026: loaded once and no error; another file under a used number stays an error. */
    static void sameFileOfTwoMods() {
        var mods = TileDefs.modFiles;
        try {
            TileDefs.modFiles = List.of(
                new TileDefs.ModFiles("Horse", List.<String[]>of(new String[] {"/m/horsemod.tiles", "2026", "HorseMod"})),
                new TileDefs.ModFiles("HorsePatch3d", List.<String[]>of(new String[] {"/m/horsemod.tiles", "2026", "HorseMod"})),
                new TileDefs.ModFiles("Other", List.<String[]>of(new String[] {"/m/other.tiles", "2026", "Other"}, new String[] {null, "300", "Gone"})));
            List<String> loaded = new ArrayList<>(), errors = new ArrayList<>();
            TileDefs.eachModFile((f, n) -> loaded.add(f + " " + n), errors::add);
            assert loaded.equals(List.of("/m/horsemod.tiles 2026")) : loaded;
            assert errors.equals(List.of("tiledef fileNumber 2026 used by more than one mod", "tiledef file \"Gone\" needed by Other not found")) : errors;
        } finally { TileDefs.modFiles = mods; }
    }

    /** IsoWorld.init loads these files in this order with these numbers: a game update that changes them must fail here. */
    static void filesMatchBytecode() {
        var m = ClassFile.of().parse(FastTest.bytes(Rewrites.ISOWORLD + ".class"));
        var init = m.methods().stream().filter(x -> x.methodName().equalsString("init") && x.methodType().equalsString("()V")).findFirst().get();
        List<String> props = new ArrayList<>(), defs = new ArrayList<>();
        String lastStr = null; Integer lastInt = null; boolean fake = false;
        for (var e : init.code().get()) {
            if (e instanceof ConstantInstruction c) {
                if (c.constantValue() instanceof String s && s.startsWith("tile_definitions/")) lastStr = s.substring("tile_definitions/".length(), s.length() - ".tiles".length());
                else if (c.constantValue() instanceof Integer i) lastInt = i;
            } else if (e instanceof InvokeInstruction i) {
                String n = i.name().stringValue();
                if (n.equals("LoadTileDefinitionsPropertyStrings")) { props.add(lastStr + ":" + lastInt); }
                else if (n.equals("LoadTileDefinitions")) { defs.add(lastStr + ":" + lastInt); }
                else if (n.equals("registerFakeJumboTree")) { assert lastInt == TileDefs.FAKE_JUMBO : "fake jumbo tree number " + lastInt; fake = true; }
            }
        }
        List<String> want = new ArrayList<>();
        for (String[] f : TileDefs.FILES) want.add(f[0] + ":" + f[1]);
        assert props.equals(want) : props + " vs " + want;
        assert defs.equals(want) : defs + " vs " + want;
        assert fake;
    }

    /** The steps of IsoWorld.init's tile definition block, each once however often it repeats: build() takes the same ones in the same order. */
    static void stepsMatchBytecode() {
        var m = ClassFile.of().parse(FastTest.bytes(Rewrites.ISOWORLD + ".class"));
        var init = m.methods().stream().filter(x -> x.methodName().equalsString("init") && x.methodType().equalsString("()V")).findFirst().get();
        List<String> got = new ArrayList<>(); boolean in = false;
        for (var e : init.code().get()) {
            if (!(e instanceof InvokeInstruction i)) continue;
            String n = i.name().stringValue(), o = i.owner().asInternalName();
            in |= n.equals("LoadTileDefinitionsPropertyStrings");
            if (in && !n.equals("getMediaPath") && (o.equals(Rewrites.ISOWORLD) || o.equals("zombie/ZomboidFileSystem")) && !got.contains(n)) got.add(n);
            if (n.equals("loadModTileDefs")) break;
        }
        assert got.equals(List.of("LoadTileDefinitionsPropertyStrings", "loadModTileDefPropertyStrings", "SetCustomPropertyValues",
            "GenerateTilePropertyLookupTables", "LoadTileDefinitions", "registerFakeJumboTree", "loadModTileDefs")) : got;
    }

    /** A mod's tile file with one tile that has a container kind the game does not know. */
    static String modTiles() throws Exception {
        var b = new java.io.ByteArrayOutputStream();
        b.write(new byte[] {116, 100, 101, 102});
        java.util.function.IntConsumer num = x -> { for (int k = 0; k < 4; k++) b.write(x >> 8 * k); };
        java.util.function.Consumer<String> str = x -> b.writeBytes((x + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        num.accept(1); num.accept(1);
        str.accept("pzbtest_box"); str.accept("pzbtest_box.png"); num.accept(1); num.accept(1); num.accept(1); num.accept(1);
        num.accept(1); str.accept("container"); str.accept("pzbtestbox");
        var f = java.io.File.createTempFile("pzbtest", ".tiles"); f.deleteOnExit();
        java.nio.file.Files.write(f.toPath(), b.toByteArray());
        return f.getPath();
    }

    static void rewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = TileDefs.tileWorld(FastTest.bytes(Rewrites.ISOWORLD + ".class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] b = TileDefs.tileSprites(FastTest.bytes(TileDefs.SPRITEMGR + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        byte[] c = TileDefs.tileMenu(FastTest.bytes(Rewrites.MAINSCREEN + ".class"), cl);
        assert c != null && ZombieMemoTest.verified(c);
        byte[] d = TileDefs.tileStart(FastTest.bytes(Rewrites.GW + ".class"), cl);
        assert d != null && ZombieMemoTest.verified(d);
        byte[] other = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert TileDefs.tileWorld(other, cl) == null && TileDefs.tileSprites(other, cl) == null && TileDefs.tileMenu(other, cl) == null && TileDefs.tileStart(other, cl) == null;
    }

    static void inertCases() {
        boolean on = TileDefs.on, started = TileDefs.started, used = TileDefs.used; var mp = TileDefs.mp;
        try {
            TileDefs.on = false; TileDefs.started = false; TileDefs.used = false;
            TileDefs.start();
            assert !TileDefs.started : "off";
            TileDefs.on = true;
            TileDefs.mp = () -> true;
            TileDefs.start();
            assert TileDefs.started && TileDefs.builder == null : "multiplayer: marked, no build";
            assert !TileDefs.install(null, null) : "no build: stock block runs";
            TileDefs.started = false; TileDefs.used = false; TileDefs.mp = () -> false;
            TileDefs.start();
            assert TileDefs.builder == null : "the rewrites did not apply here: no build";
            assert !TileDefs.building();
            Object s = new Object();
            assert TileDefs.managerFor(null) == null : "not the build thread";
        } finally { TileDefs.on = on; TileDefs.started = started; TileDefs.used = used; TileDefs.mp = mp; TileDefs.builder = null; }
    }

    static String game() {
        String g = System.getProperty("pz.game");   // build.sh passes the game folder; the media files are not on the class path
        return new java.io.File(g, "media/tile_definitions/newtiledefinitions.tiles").isFile() ? g : null;
    }

    /** The preload's private manager, installed into another manager, holds what the stock loaders put into one directly. Needs the game's media files. */
    static void buildInstallSameSprites() throws Exception {
        String g = game();
        if (g == null) { System.out.println("tileDefs: game media not found, differential test skipped"); return; }
        var w = zombie.iso.IsoWorld.instance;
        var media = TileDefs.media; var mods = TileDefs.modFiles;
        String mod = modTiles(); int modNumber = 999;
        TileDefs.modFiles = List.of(new TileDefs.ModFiles("pzbtest", List.<String[]>of(new String[] {mod, "" + modNumber, "pzbtest"})));
        TileDefs.media = p -> g + "/media/" + p;
        boolean on = TileDefs.on;
        try {
            // stock sequence into a manager of its own
            var stock = new zombie.iso.sprite.IsoSpriteManager();
            w.getTileImageNames().clear();
            for (String[] f : TileDefs.FILES) w.LoadTileDefinitionsPropertyStrings(stock, TileDefs.media.apply("tile_definitions/" + f[0] + ".tiles"), Integer.parseInt(f[1]));
            w.LoadTileDefinitionsPropertyStrings(stock, mod, modNumber);
            var custom = zombie.iso.IsoWorld.class.getDeclaredMethod("SetCustomPropertyValues"); custom.setAccessible(true); custom.invoke(w);
            var gen = zombie.iso.IsoWorld.class.getDeclaredMethod("GenerateTilePropertyLookupTables"); gen.setAccessible(true); gen.invoke(w);
            for (String[] f : TileDefs.FILES) w.LoadTileDefinitions(stock, TileDefs.media.apply("tile_definitions/" + f[0] + ".tiles"), Integer.parseInt(f[1]));
            var jumbo = zombie.iso.IsoWorld.class.getDeclaredMethod("registerFakeJumboTree", zombie.iso.sprite.IsoSpriteManager.class, int.class); jumbo.setAccessible(true); jumbo.invoke(w, stock, TileDefs.FAKE_JUMBO);
            w.LoadTileDefinitions(stock, mod, modNumber);
            assert "pzbtestbox".equals(stock.namedMap.get("pzbtest_box_0").getProperties().get("container")) : "the game's own steps";
            List<String> imagesStock = new ArrayList<>(w.getTileImageNames());
            // the preload build on its own thread, then installed into a fresh manager
            TileDefs.on = true; TileDefs.used = false; TileDefs.failed = false; TileDefs.built = false; TileDefs.cursor = 0;
            TileDefs.modIds = new ArrayList<>(zombie.ZomboidFileSystem.instance.getModIDs()); TileDefs.lang = String.valueOf(zombie.core.Translator.getLanguage());
            Thread t = new Thread(TileDefs::build, "test build");
            TileDefs.builder = t; TileDefs.started = true;
            t.start(); t.join();
            assert TileDefs.built && !TileDefs.failed : "build";
            assert new ArrayList<>(w.getTileImageNames()).equals(imagesStock) : "tile image list";
            TileDefs.bindSome();
            var global = new zombie.iso.sprite.IsoSpriteManager();
            assert TileDefs.install(w, global);
            assert global.namedMap.size() == stock.namedMap.size() : global.namedMap.size() + " vs " + stock.namedMap.size();
            assert global.intMap.size() == stock.intMap.size();
            var pm = zombie.iso.sprite.IsoSprite.class.getDeclaredField("parentManager"); pm.setAccessible(true);
            assert "pzbtestbox".equals(global.namedMap.get("pzbtest_box_0").getProperties().get("container")) : "a mod's own container kind: " + global.namedMap.get("pzbtest_box_0").getProperties().get("container");
            for (var e : stock.namedMap.entrySet()) {
                var s = e.getValue(); var o = global.namedMap.get(e.getKey());
                assert o != null : e.getKey();
                assert o.id == s.id && o.getTileType() == s.getTileType() : e.getKey();
                if (!e.getKey().isEmpty()) assert pm.get(o) == global : "parent manager of " + e.getKey();
                assert o.getProperties().toString().equals(s.getProperties().toString()) : "properties of " + e.getKey();
            }
            assert !TileDefs.install(w, global) : "once per boot";
        } finally { TileDefs.media = media; TileDefs.modFiles = mods; TileDefs.on = on; TileDefs.builder = null; TileDefs.started = false; TileDefs.used = false; TileDefs.built = false; TileDefs.priv = null; }
    }
}
