package pzbutter;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.fboRenderChunk.FBORenderLevels;
import zombie.iso.fboRenderChunk.ObjectRenderInfo;
import zombie.iso.fboRenderChunk.ObjectRenderLayer;

/** translucentMarks: the game's three loops find the same objects with the marks as without, also after everything that changes them. */
final class SeeThroughTest {
    private static final ObjectRenderLayer[] LAYERS = {ObjectRenderLayer.None, ObjectRenderLayer.Floor, ObjectRenderLayer.MinusFloor, ObjectRenderLayer.Translucent, ObjectRenderLayer.TranslucentSE};

    static void run() throws Exception {
        boolean on = SeeThrough.on;
        try {
            SeeThrough.on = true;
            Random r = new Random(5);
            for (int round = 0; round < 300; round++) level(r);

            List<IsoObject> many = objects(r, SeeThrough.MAX + 1);
            IsoChunk c = chunk();
            var l = (SeeThrough) SeeThrough.list(new ArrayList<>());
            SeeThrough.level(c, 0, 0, l);
            assert SeeThrough.next(square(c, 1, 1, 0), many, 0, 0, many.size(), ObjectRenderLayer.Translucent) == 0 : "too many objects: the game's own search";
            IsoGridSquare other = square(chunk(), 1, 1, 0);
            List<IsoObject> none = List.of(object(ObjectRenderLayer.Floor));
            assert SeeThrough.next(other, none, 0, 0, 1, ObjectRenderLayer.Translucent) == 0 : "a square of another chunk: the game's own search";
            SeeThrough.level(c, 0, 0, new ArrayList<IsoGridSquare>());
            assert SeeThrough.next(square(c, 1, 1, 0), none, 0, 0, 1, ObjectRenderLayer.Translucent) == 0 : "a list the game made: its own search";
            SeeThrough.on = false;
            var plain = new ArrayList<IsoGridSquare>();
            assert SeeThrough.list(plain) == plain : "off: the game's list";
        } finally { SeeThrough.on = on; SeeThrough.leave(); }

        var cl = ClassLoader.getSystemClassLoader();
        byte[] cell = FastTest.bytes(BakeRewrites.CELL + ".class"), pair = FastTest.bytes("zombie/iso/fboRenderChunk/FBORenderLevels$NLevels.class");
        byte[] loops = BakeRewrites.seeThroughLoops(cell, cl), list = BakeRewrites.seeThroughList(pair, cl);
        assert loops != null && ZombieMemoTest.verified(loops) : "a loop of the see-through pass has another shape";
        assert list != null && ZombieMemoTest.verified(list) : "the level pair has another shape";
        assert BakeRewrites.seeThroughLoops(BakeRewrites.translucentOrder(cell, cl), cl) != null : "after translucentOrderCache";
        assert BakeRewrites.seeThroughLoops(pair, cl) == null && BakeRewrites.seeThroughList(cell, cl) == null;
    }

    /** One pair of levels through some frames, with the changes the game makes in between. */
    private static void level(Random r) throws Exception {
        IsoChunk c = chunk();
        var l = (SeeThrough) SeeThrough.list(new ArrayList<>());
        FBORenderLevels levels = c.getRenderLevels(0);
        for (Object n : (Object[]) Game.peek(FBORenderLevels.class, "fbos", levels)) if ((int) Game.peek(n.getClass(), "minLevel", n) == 0) Game.poke(n.getClass(), "translucentNonFloor", n, l);
        assert levels.getCachedSquares_TranslucentNonFloor(1) == l;
        IsoGridSquare[] squares = {square(c, 0, 0, 0), square(c, 7, 7, 0), square(c, 0, 0, 1), square(c, 7, 7, 1)};
        List<List<IsoObject>> objects = new ArrayList<>();
        for (IsoGridSquare s : squares) { objects.add(objects(r, r.nextInt(6))); l.add(s); }
        for (int frame = 0; frame < 12; frame++) {
            for (int z = 0; z < 2; z++) {
                SeeThrough.level(c, 0, z, l);
                for (int i = 0; i < squares.length; i++) {
                    if (squares[i].z != z) continue;
                    // in the game's order: drawing a see-through object may give it an outline before the outlines are looked for
                    same(squares[i], objects.get(i), 0);
                    for (IsoObject o : objects.get(i)) if (seeThrough(o) && r.nextInt(4) == 0) o.getRenderInfo(0).cutawayOutline = true;
                    same(squares[i], objects.get(i), 1);
                    same(squares[i], objects.get(i), 2);
                }
            }
            int i = r.nextInt(squares.length);
            List<IsoObject> of = objects.get(i);
            switch (r.nextInt(5)) {
                case 0 -> {   // a new object has a layer once the game has worked it out, which reports it
                    IsoObject o = object(LAYERS[r.nextInt(LAYERS.length)]);
                    of.add(o);
                    SeeThrough.changed(0, squares[i], o);
                }
                case 1 -> { if (!of.isEmpty()) of.remove(0); }
                case 2 -> {   // the level's picture is made again
                    l.clear();
                    for (List<IsoObject> all : objects) for (IsoObject o : all) set(o, r);
                    for (IsoGridSquare s : squares) l.add(s);
                }
                case 3 -> {   // a joined roof gives one object a new layer
                    if (of.isEmpty()) continue;
                    IsoObject o = of.get(r.nextInt(of.size()));
                    set(o, r);
                    o.getRenderInfo(0).cutawayOutline = false;
                    SeeThrough.changed(0, squares[i], o);
                }
                default -> { }
            }
        }
    }

    /** What the loop of the game draws, one step at a time with and without the marks. */
    private static void same(IsoGridSquare s, List<IsoObject> objects, int what) {
        List<IsoObject> want = new ArrayList<>(), got = new ArrayList<>();
        int size = objects.size();
        for (int i = 0; i < size; i++) if (is(objects.get(i), what)) want.add(objects.get(i));
        for (int i = 0; ; i++) {
            i = what == 2 ? SeeThrough.nextOutline(s, objects, i, 0, size, false)
                : SeeThrough.next(s, objects, i, 0, size, what == 0 ? ObjectRenderLayer.Translucent : ObjectRenderLayer.TranslucentSE);
            if (i >= size) break;
            if (is(objects.get(i), what)) got.add(objects.get(i));
        }
        assert got.equals(want) : "kind " + what + ": " + got.size() + " of " + want.size();
    }

    private static boolean is(IsoObject o, int what) {
        ObjectRenderInfo i = o.getRenderInfo(0);
        return what == 2 ? i.cutawayOutline : i.layer == (what == 0 ? ObjectRenderLayer.Translucent : ObjectRenderLayer.TranslucentSE);
    }

    private static boolean seeThrough(IsoObject o) { return is(o, 0) || is(o, 1); }

    private static void set(IsoObject o, Random r) {
        o.getRenderInfo(0).layer = LAYERS[r.nextInt(LAYERS.length)];
        o.getRenderInfo(0).cutawayOutline = r.nextInt(5) == 0;
    }

    private static List<IsoObject> objects(Random r, int n) throws Exception {
        List<IsoObject> l = new ArrayList<>();
        for (int i = 0; i < n; i++) { l.add(object(ObjectRenderLayer.None)); set(l.get(i), r); }
        return l;
    }

    private static IsoObject object(ObjectRenderLayer layer) throws Exception {
        IsoObject o = (IsoObject) ModScanTest.unsafe().allocateInstance(IsoObject.class);
        Game.poke(IsoObject.class, "renderInfo", o, new ObjectRenderInfo[4]);
        o.getRenderInfo(0).layer = layer;
        return o;
    }

    private static IsoGridSquare square(IsoChunk c, int x, int y, int z) throws Exception {
        IsoGridSquare s = (IsoGridSquare) ModScanTest.unsafe().allocateInstance(IsoGridSquare.class);
        s.chunk = c; s.x = x; s.y = y; s.z = z;
        return s;
    }

    private static IsoChunk chunk() throws Exception {
        IsoChunk c = (IsoChunk) ModScanTest.unsafe().allocateInstance(IsoChunk.class);
        Game.poke(IsoChunk.class, "renderLevels", c, new FBORenderLevels[4]);
        return c;
    }
}
