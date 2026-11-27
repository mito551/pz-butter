package pzbutter;

import java.util.HashMap;
import zombie.iso.sprite.IsoSprite;

/** mapObjectsFast: a name counts for exactly the maps that hold it, a kept answer dies with its registry, and both rewrites verify. */
final class MapGateTest {
    static void run() throws Exception {
        answersFollowTheRegistry();
        rewrites();
        MapGate.guard.on = false;
        check(!MapGate.nothing(null, MapGate.NEW), "off: the game walks");
        MapGate.onNew = MapGate.onLoad = null;
    }

    private static final class Keeper implements MapStamp {
        int stamp;
        @Override public int pzb$mapStamp() { return stamp; }
        @Override public void pzb$mapStamp(int s) { stamp = s; }
    }

    private static void answersFollowTheRegistry() {
        var n = new HashMap<String, Object>();
        var l = new HashMap<String, Object>();
        MapGate.onNew = n;
        MapGate.onLoad = l;
        MapGate.reset();
        MapGate.refresh();
        Keeper s = new Keeper();
        check(MapGate.named(s, "a") == 0 && s.stamp != 0, "nothing registered, and kept");
        check(MapGate.of(null, "a") == 0 && MapGate.of(null, "") == 0 && MapGate.of(null, null) == 0, "no sprite");
        n.put("a", 1);
        MapGate.refresh();
        check(MapGate.named(s, "a") == MapGate.NEW, "a registration is seen");
        l.put("a", 1);
        MapGate.refresh();
        check(MapGate.named(s, "a") == (MapGate.NEW | MapGate.LOAD), "both maps");
        n.clear(); l.clear();
        n.put("b", 1); l.put("b", 1);
        MapGate.reset();
        MapGate.refresh();
        check(MapGate.named(s, "a") == 0, "after a reset, the same sizes do not keep the old answer");
        IsoSprite plain = new IsoSprite();
        check(MapGate.of(plain, "b") == (MapGate.NEW | MapGate.LOAD), "a nameless sprite uses the object's name");
        plain.name = "b";
        check(MapGate.of(plain, "a") == (MapGate.NEW | MapGate.LOAD), "the sprite's name wins; without the added field it is looked up");
    }

    private static void rewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = MapGate.rewrite(FastTest.bytes(MapGate.OBJECTS + ".class"), l);
        check(out != null && FastTransform.verifyError(out, l) == null, "the hooks verify");
        byte[] sprite = MapGate.stamps(FastTest.bytes(MapGate.SPRITE + ".class"), l);
        check(sprite != null && FastTransform.verifyError(sprite, l) == null && MapGate.stamps(sprite, l) == null, "the field verifies, once");
        check(MapGate.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null && MapGate.stamps(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("MapGateTest: " + what); }
}
