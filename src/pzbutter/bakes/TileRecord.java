package pzbutter.bakes;

import zombie.iso.IsoObject;
import zombie.iso.sprite.IsoSprite;

/** Plan spec-gaps Task 2.9 (C-515): the see-through pass's plain objects, drawn into a recorder by the frame workers. So far only the rule which objects those are. */
public final class TileRecord {
    private TileRecord() {}

    /**
     * True when drawing o changes nothing but the draw list and per-thread scratch, so any thread may do it: exactly the plain class (doors,
     * windows, trees and the rest have their own render), drawn before (the first draw starts its fade), its fade finished (each draw moves it a step), and none of the extras that keep
     * state of their own: highlight, wind or damage effect, overlay, attached or child sprites, blood, roof seams, a 3D model.
     */
    public static boolean plain(IsoObject o, int player) {
        if (o.getClass() != IsoObject.class || o.square == null || o.neverDoneAlpha) return false;
        IsoSprite s = o.sprite;
        return s != null && s.spriteModel == null && s.getRoofProperties() == null
            && o.getAlpha(player) == o.getRenderInfo(player).targetAlpha && o.getTargetAlpha(player) == o.getAlpha(player)
            && !o.isHighlighted(player) && !o.isOutlineHighlight(player) && o.getObjectRenderEffectsToApply() == null
            && o.overlaySprite == null && empty(o.attachedAnimSprite) && empty(o.getChildSprites()) && empty(o.wallBloodSplats)
            && !o.hasAnimatedAttachments();
    }

    private static boolean empty(java.util.List<?> l) { return l == null || l.isEmpty(); }
}
