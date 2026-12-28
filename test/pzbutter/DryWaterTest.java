package pzbutter;

import org.joml.Matrix3f;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWaterFlow;
import zombie.iso.IsoWaterGeometry;
import zombie.iso.SpriteDetails.IsoFlagType;

/** dryWaterShared: dry squares share one water object, every other square keeps its own, and the shared one never enters the game's pool. */
final class DryWaterTest {
    static void run() throws Exception {
        byte[] b = DryWater.rewrite(FastTest.bytes("zombie/iso/IsoGridSquare.class"), DryWaterTest.class.getClassLoader());
        ZombieMemoTest.verified(b);
        assert XmlShareTest.count(b, "pzbutter/DryWater", "init") == 1 && XmlShareTest.count(b, "pzbutter/DryWater", "shared") == 1;

        @SuppressWarnings("unchecked") var zones = (java.util.List<Matrix3f>) Game.peek(IsoWaterFlow.class, "ZONES", null);
        var before = new java.util.ArrayList<>(zones);
        try {
            zones.clear();
            IsoGridSquare one = new IsoGridSquare(null, null, 10, 10, 0), two = new IsoGridSquare(null, null, 900, 40, 0), wet = new IsoGridSquare(null, null, 11, 10, 0);
            IsoWaterGeometry a = DryWater.init(new IsoWaterGeometry(), one), c = DryWater.init(new IsoWaterGeometry(), two);
            assert a == c && DryWater.shared(a) && !a.isValid() && !a.isShore() : "dry land shares one";

            wet.getProperties().set(IsoFlagType.water);
            IsoWaterGeometry own = new IsoWaterGeometry();
            assert DryWater.init(own, wet) == own && own.hasWater() && !DryWater.shared(own) : "water keeps its own";

            var zone = new Matrix3f();   // a shore zone over the stand-in's place and over the first square
            zone.m00 = 0; zone.m02 = 20; zone.m01 = 0; zone.m10 = 20; zone.m11 = 0;
            zones.add(zone);
            own = new IsoWaterGeometry();
            assert DryWater.init(own, one) == own && own.isShore() : "a dry square in a shore zone keeps its own";
            assert DryWater.init(new IsoWaterGeometry(), two) == a && !a.isShore() : "the shared one is outside every shore zone";
            assert !DryWater.shared(null);
        } finally { zones.clear(); zones.addAll(before); }
    }
}
