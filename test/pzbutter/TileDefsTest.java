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
        rewrites();
        inertCases();
        buildInstallSameSprites();
    }

    /** IsoWorld.init loads these files in this order with these numbers: a game update that changes them must fail here. */
    static void filesMatchBytecode() {
        var m = ClassFile.of().parse(FastTest.bytes(BootRewrites.ISOWORLD + ".class"));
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

    static void rewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] a = BootRewrites.tileWorld(FastTest.bytes(BootRewrites.ISOWORLD + ".class"), cl);
        assert a != null && ZombieMemoTest.verified(a);
        byte[] b = BootRewrites.tileSprites(FastTest.bytes(BootRewrites.SPRITEMGR + ".class"), cl);
        assert b != null && ZombieMemoTest.verified(b);
        byte[] c = BootRewrites.tileMenu(FastTest.bytes(BootRewrites.MAINSCREEN + ".class"), cl);
        assert c != null && ZombieMemoTest.verified(c);
        byte[] d = BootRewrites.tileStart(FastTest.bytes(BootRewrites.GW + ".class"), cl);
        assert d != null && ZombieMemoTest.verified(d);
        byte[] other = FastTest.bytes("zombie/characters/IsoZombie.class");
        assert BootRewrites.tileWorld(other, cl) == null && BootRewrites.tileSprites(other, cl) == null && BootRewrites.tileMenu(other, cl) == null && BootRewrites.tileStart(other, cl) == null;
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
        var media = TileDefs.media;
        TileDefs.media = p -> g + "/media/" + p;
        boolean on = TileDefs.on;
        try {
            // stock sequence into a manager of its own
            var stock = new zombie.iso.sprite.IsoSpriteManager();
            w.getTileImageNames().clear();
            for (String[] f : TileDefs.FILES) w.LoadTileDefinitionsPropertyStrings(stock, TileDefs.media.apply("tile_definitions/" + f[0] + ".tiles"), Integer.parseInt(f[1]));
            var gen = zombie.iso.IsoWorld.class.getDeclaredMethod("GenerateTilePropertyLookupTables"); gen.setAccessible(true); gen.invoke(w);
            for (String[] f : TileDefs.FILES) w.LoadTileDefinitions(stock, TileDefs.media.apply("tile_definitions/" + f[0] + ".tiles"), Integer.parseInt(f[1]));
            var jumbo = zombie.iso.IsoWorld.class.getDeclaredMethod("registerFakeJumboTree", zombie.iso.sprite.IsoSpriteManager.class, int.class); jumbo.setAccessible(true); jumbo.invoke(w, stock, TileDefs.FAKE_JUMBO);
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
            int checked = 0;
            for (var e : stock.namedMap.entrySet()) {
                var s = e.getValue(); var o = global.namedMap.get(e.getKey());
                assert o != null : e.getKey();
                assert o.id == s.id && o.getTileType() == s.getTileType() : e.getKey();
                if (!e.getKey().isEmpty()) assert pm.get(o) == global : "parent manager of " + e.getKey();
                if (++checked % 97 == 0) assert o.getProperties().toString().equals(s.getProperties().toString()) : "properties of " + e.getKey();
            }
            assert !TileDefs.install(w, global) : "once per boot";
        } finally { TileDefs.media = media; TileDefs.on = on; TileDefs.builder = null; TileDefs.started = false; TileDefs.used = false; TileDefs.built = false; TileDefs.priv = null; }
    }
}
