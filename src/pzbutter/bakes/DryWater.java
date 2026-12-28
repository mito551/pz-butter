package pzbutter;

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.concurrent.atomic.LongAdder;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWaterFlow;
import zombie.iso.IsoWaterGeometry;

/**
 * dryWaterShared: every square keeps an object of its own that says whether it has water, made on the first question and read again for every
 * sprite drawn on it. On dry land they all say no, so those squares share one: it is always in the processor's cache, and a square needs some 200
 * bytes less. A square in a mapped shore zone keeps its own, because isShore() asks for the position. The shared one never goes to the game's pool.
 */
public final class DryWater {
    private DryWater() {}

    private static final class Shared {
        /** Stands for all dry squares: no cell, no chunk, nothing on it. */
        static final IsoGridSquare PLACE;
        /** Null when it could not be made: every square keeps its own then. */
        static final IsoWaterGeometry DRY;

        static {
            IsoGridSquare place = null;
            IsoWaterGeometry dry = null;
            try { dry = new IsoWaterGeometry().init(place = new IsoGridSquare(null, null, 0, 0, 0)); }
            catch (Throwable t) { Log.say("dryWaterShared: every square keeps its own: " + t); }
            PLACE = place;
            DRY = dry;
        }
    }

    private static final LongAdder SHARED = Work.counter("dryWaterShared");

    /** In place of {@code water.init(square)} in getWater: what the square keeps, or null as the game's init (its caller cleans up). */
    public static IsoWaterGeometry init(IsoWaterGeometry water, IsoGridSquare square) throws Exception {
        IsoWaterGeometry made = water.init(square);
        if (made == null || made.isValid() || IsoWaterFlow.getShore(square.x, square.y) == 0 || Shared.DRY == null) return made;
        IsoGridSquare place = Shared.PLACE;
        if (IsoWaterFlow.getShore(place.x, place.y) == 0) { place.x = square.x; place.y = square.y; }   // another map: its shore zones lie elsewhere
        IsoWaterGeometry.pool.release(water);
        SHARED.increment();
        return Shared.DRY;
    }

    /** Whether this is the shared one, which clearWater must not hand to the pool. */
    public static boolean shared(IsoWaterGeometry water) { return water != null && water == Shared.DRY; }

    private static final ClassDesc SELF = ClassDesc.of("pzbutter.DryWater"), WATER = ClassDesc.of("zombie.iso.IsoWaterGeometry"), SQUARE = ClassDesc.of("zombie.iso.IsoGridSquare");

    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        String sq = "zombie/iso/IsoGridSquare";
        byte[] out = Edit.in(bytes, loader, sq, "getWater()Lzombie/iso/IsoWaterGeometry;", Edit.at(1, Edit.call("zombie/iso/IsoWaterGeometry", "init", null), (cb, e, n) -> {
            var none = cb.newLabel();
            cb.invokestatic(SELF, "init", MethodTypeDesc.of(WATER, WATER, SQUARE)).dup().ifnull(none);
            cb.dup().aload(0).swap().putfield(SQUARE, "water", WATER);
            cb.labelBinding(none);
        }));
        return Edit.in(out, loader, sq, "clearWater()V", Edit.start(cb -> {
            var own = cb.newLabel();
            cb.aload(0).getfield(SQUARE, "water", WATER).invokestatic(SELF, "shared", MethodTypeDesc.of(ConstantDescs.CD_boolean, WATER)).ifeq(own);
            cb.aload(0).aconst_null().putfield(SQUARE, "water", WATER).return_().labelBinding(own);
        }));
    }
}
