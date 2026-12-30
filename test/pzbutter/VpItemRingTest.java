package pzbutter;

import java.util.ArrayList;
import zombie.core.skinnedmodel.model.ExtendedPlacementDrawer;
import zombie.core.skinnedmodel.model.WorldItemModelDrawer;
import zombie.core.textures.TextureDraw;

/** Viewpoint's own capture: it leaves the ring of an item under extended placement in the frame; patched, the ring is gone and the model is captured as before. */
public final class VpItemRingTest {
    public static void run() throws Exception {
        if (VpJar.missing("VpItemRingTest")) return;
        var model = (TextureDraw.GenericDrawer) VpJar.blank(WorldItemModelDrawer.class);
        var stock = new VpJar.Loader().load(VpItemRing.CLS);
        assert !take(stock, true, new ExtendedPlacementDrawer(), 0) : "Viewpoint as it is leaves the ring in the frame; if it takes it now, this patch can go";
        var ours = new VpJar.Loader().with(VpItemRing.CLS, VpItemRing::rewrite).load(VpItemRing.CLS);
        assert take(ours, true, new ExtendedPlacementDrawer(), 0) : "the ring is out of the frame and not among the captured models";
        assert !take(ours, false, new ExtendedPlacementDrawer(), 0) : "not capturing (isometric view): the ring stays";
        assert take(ours, true, model, 1) : "models are captured as before";
        assert !take(ours, false, model, 0) : "and left alone outside a capture";
    }

    /** capture's answer (true: not drawn by the game); checks how many drawers it kept. */
    private static boolean take(Class<?> models, boolean capturing, TextureDraw.GenericDrawer d, int kept) throws Exception {
        var sink = new ArrayList<Object>();
        VpJar.field(models, "sink").set(null, sink);
        VpJar.field(models, "capturing").setBoolean(null, capturing);
        boolean took = (boolean) VpJar.method(models, "capture", TextureDraw.GenericDrawer.class).invoke(null, d);
        assert sink.size() == kept : sink;
        return took;
    }
}
