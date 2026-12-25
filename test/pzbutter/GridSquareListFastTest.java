package pzbutter;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.areas.IsoBuilding;
import zombie.iso.objects.IsoDeadBody;
import zombie.iso.objects.IsoGenerator;
import zombie.iso.objects.IsoTree;
import zombie.iso.sprite.IsoSprite;

/** cutawayFast: what a square finds among its objects, and whether a building hides the player, is the game's own answer on random squares and buildings. */
final class GridSquareListFastTest {
    static void run() throws Exception {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] square = GridSquareListFast.rewrite(FastTest.bytes(GridSquareListFast.CLS + ".class"), l), cell = IsoCellListFast.rewrite(FastTest.bytes(IsoCellListFast.CLS + ".class"), l);
        check(square != null && cell != null, "the installed game has the known shapes");
        check(FastTransform.verifyError(square, l) == null, "the square verifies: " + FastTransform.verifyError(square, l));
        check(FastTransform.verifyError(cell, l) == null, "the cell verifies: " + FastTransform.verifyError(cell, l));
        byte[] other = FastTest.bytes("zombie/GameWindow.class");
        check(GridSquareListFast.rewrite(other, l) == null && IsoCellListFast.rewrite(other, l) == null, "another class");
        CorpseFliesFastTest.sandboxOptions();   // a zombie as text asks them
        RepairableWindowsFastTest.withProperties(Map.of("CustomName", List.of("Tree Stump", "ironOre1", "Lamp"), "Bush", List.of()), () -> {
            try { squares(); } catch (Exception e) { throw new AssertionError(e); }
        });
        buildings();
        System.out.println("GridSquareListFastTest ok");
    }

    private static Map<String, Function<IsoGridSquare, Object>[]> questions() {
        var q = new LinkedHashMap<String, Function<IsoGridSquare, Object>[]>();
        ask(q, "hasGrassLike", IsoGridSquare::hasGrassLike, GridSquareListFast::hasGrassLike);
        ask(q, "getTree", IsoGridSquare::getTree, GridSquareListFast::getTree);
        ask(q, "getStump", IsoGridSquare::getStump, GridSquareListFast::getStump);
        ask(q, "getOre", IsoGridSquare::getOre, GridSquareListFast::getOre);
        ask(q, "getBush", IsoGridSquare::getBush, GridSquareListFast::getBush);
        ask(q, "getGrass", IsoGridSquare::getGrass, GridSquareListFast::getGrass);
        ask(q, "getFloor", IsoGridSquare::getFloor, GridSquareListFast::getFloor);
        ask(q, "getWall north", s -> s.getWall(true), s -> GridSquareListFast.getWall(s, true));
        ask(q, "getWall west", s -> s.getWall(false), s -> GridSquareListFast.getWall(s, false));
        ask(q, "getDeadBody", IsoGridSquare::getDeadBody, GridSquareListFast::getDeadBody);
        ask(q, "getZombie", IsoGridSquare::getZombie, GridSquareListFast::getZombie);
        ask(q, "getPlayer", IsoGridSquare::getPlayer, GridSquareListFast::getPlayer);
        ask(q, "getGenerator", IsoGridSquare::getGenerator, GridSquareListFast::getGenerator);
        return q;
    }

    @SuppressWarnings("unchecked")
    private static void ask(Map<String, Function<IsoGridSquare, Object>[]> q, String name, Function<IsoGridSquare, Object> game, Function<IsoGridSquare, Object> ours) { q.put(name, new Function[] {game, ours}); }

    private static Object answer(Function<IsoGridSquare, Object> f, IsoGridSquare s) {
        try { return f.apply(s); } catch (RuntimeException e) { return e.getClass(); }   // an empty place in the list: where the game throws, so do we
    }

    private static final String[] SPRITES = {"e_newgrass_1_0", "blends_grassoverlays_01_4", "d_plants_1_7", "d_generic_1_3", "vegetation_groundcover_01_2", "walls_exterior_house_01_1", "floors_interior_01_0", null};

    private static void squares() throws Exception {
        long seed = System.nanoTime();
        Random r = new Random(seed);
        var questions = questions();
        var hits = new LinkedHashMap<String, Integer>();
        for (int n = 0; n < 6000; n++) {
            IsoGridSquare s = (IsoGridSquare) ModScanTest.unsafe().allocateInstance(IsoGridSquare.class);
            boolean linked = r.nextInt(4) == 0;   // a build or a mod with another kind of list
            Game.poke(IsoGridSquare.class, "objects", s, list(linked, objects(r, r.nextInt(7), n % 10 == 0)));
            Game.poke(IsoGridSquare.class, "specialObjects", s, r.nextInt(5) == 0 ? null : list(linked, some(r, IsoGenerator.class, IsoObject.class)));
            Game.poke(IsoGridSquare.class, "movingObjects", s, some(r, IsoZombie.class, IsoPlayer.class));
            Game.poke(IsoGridSquare.class, "staticMovingObjects", s, some(r, IsoDeadBody.class, IsoZombie.class));
            for (var q : questions.entrySet()) {
                Object want = answer(q.getValue()[0], s), got = answer(q.getValue()[1], s);
                if (want instanceof Class && q.getKey().equals("hasGrassLike") && got == Boolean.TRUE) continue;   // the game reads on to an empty place after the first grass
                check(want instanceof Boolean ? want.equals(got) : want == got, "seed " + seed + " square " + n + " " + q.getKey() + ": the game says " + want + ", ours " + got);
                if (want != null && want != Boolean.FALSE && !(want instanceof Class)) hits.merge(q.getKey(), 1, Integer::sum);
            }
        }
        for (String q : questions.keySet()) check(hits.getOrDefault(q, 0) > 50, q + " found something: " + hits);
    }

    private static List<Object> list(boolean linked, List<Object> l) { return linked ? new LinkedList<>(l) : l; }

    private static ArrayList<Object> some(Random r, Class<?>... kinds) throws Exception {
        var l = new ArrayList<Object>();
        for (int i = r.nextInt(4); i > 0; i--) l.add(r.nextInt(6) == 0 ? null : ModScanTest.unsafe().allocateInstance(kinds[r.nextInt(kinds.length)]));
        return l;
    }

    private static ArrayList<Object> objects(Random r, int n, boolean emptyPlaces) throws Exception {
        var l = new ArrayList<Object>();
        for (int i = 0; i < n; i++) {
            if (emptyPlaces && r.nextInt(5) == 0) { l.add(null); continue; }
            IsoObject o = (IsoObject) ModScanTest.unsafe().allocateInstance(r.nextInt(12) == 0 ? IsoTree.class : IsoObject.class);
            if (r.nextInt(10) != 0) {
                IsoSprite s = new IsoSprite();
                s.name = SPRITES[r.nextInt(SPRITES.length)];
                s.tilesetName = r.nextInt(15) == 0 ? "f_bushes_1" : "other";
                s.cutN = r.nextInt(5) == 0;
                s.cutW = r.nextInt(5) == 0;
                var p = s.getProperties();
                if (r.nextInt(4) == 0) p.set(IsoFlagType.WallSE);
                if (r.nextInt(6) == 0) p.set(IsoFlagType.solidfloor);
                if (r.nextInt(15) == 0) p.set("Bush", "");
                if (r.nextInt(6) == 0) p.set("CustomName", List.of("Tree Stump", "ironOre1", "Lamp").get(r.nextInt(3)));
                o.sprite = s;
            }
            l.add(o);
        }
        return l;
    }

    private static void buildings() throws Exception {
        var u = ModScanTest.unsafe();
        IsoCell cell = (IsoCell) u.allocateInstance(IsoCell.class);
        var hiding = new ArrayList<ArrayList<IsoBuilding>>(Arrays.asList(new ArrayList<>(), new ArrayList<>()));
        Game.poke(IsoCell.class, "playerOccluderBuildings", cell, hiding);
        Game.poke(IsoCell.class, "buildingRectTemp", cell, new Rectangle());
        IsoGridSquare s = (IsoGridSquare) u.allocateInstance(IsoGridSquare.class);
        long seed = System.nanoTime();
        Random r = new Random(seed);
        int yes = 0;
        for (int n = 0; n < 400; n++) {
            var list = hiding.get(1);
            list.clear();
            for (int i = r.nextInt(4); i > 0; i--) {
                IsoBuilding b = (IsoBuilding) u.allocateInstance(IsoBuilding.class);
                b.def = (BuildingDef) u.allocateInstance(BuildingDef.class);
                b.def.x = r.nextInt(30) - 5;
                b.def.y = r.nextInt(30) - 5;
                b.def.x2 = b.def.x + r.nextInt(12) - 3;   // a building without a size too
                b.def.y2 = b.def.y + r.nextInt(12) - 3;
                list.add(b);
            }
            for (s.y = -8; s.y < 40; s.y++) for (s.x = -8; s.x < 40; s.x++) {
                boolean want = cell.CanBuildingSquareOccludePlayer(s, 1), got = IsoCellListFast.canBuildingSquareOccludePlayer(cell, s, 1);
                check(want == got, "seed " + seed + " round " + n + " square " + s.x + "," + s.y + ": the game says " + want + ", ours " + got);
                if (want) yes++;
            }
        }
        check(yes > 5000, "some squares were hidden: " + yes);
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("gridSquareList: " + what); }
}
