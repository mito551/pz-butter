package pzbutter;

/**
 * vpPackLampFix (master plan 7.5; TODO 4.30). Held: OFF unless -Dpzbutter.vp.packLampFix=true. In shader-pack mode every shadow-casting
 * lamp costs each pixel min(lampField, lampShadow): a floor-plan texture fetch plus a storey test on top of the shadow. The edit keeps the
 * shadow only. The result only scales down the grid's lamp light, so where the floor-plan field alone said "blocked" (walls, floors) the
 * light is now darkened less; it is never brighter than with lamp shadows off. The older Viewpoint Fixes mod paired this with a second
 * edit at the call site (a different brightness to compare the lamps against, and a different outdoors flag). It is left out on purpose:
 * it does not touch the blocked test, it samples the light atlas twice more per pixel, and what picture problem it answered is not
 * known. So an in-game verdict here is about this one-line edit, not about that mod's look. Keep it only if GPU time in a lamp-heavy
 * night scene drops (Viewpoint's GpuParts overlay) and the picture is acceptable. The shader is read by Viewpoint from its own jar;
 * only the one line searched for is named here.
 */
public final class VpPackLamp {
    private VpPackLamp() {}

    public static final AddonGate gate = AddonGate.held(VpGateConfig.CFG, "packLampFix");

    static final String PIECE = "iris/mesh_fragment.glsl";
    static final String STOCK = "return min(vp_lampField(i, pos, n), vp_lampShadow(i, pos, n));";
    static final String EDIT = "return vp_lampShadow(i, pos, n);";

    private static boolean said;

    /** IrisLibrary.load's answer for one piece: edited when the line is there exactly once, else as it came. */
    public static String patch(String piece, String text) {
        if (!gate.on || text == null || !PIECE.equals(piece)) return text;
        int at = text.indexOf(STOCK);
        boolean once = at >= 0 && text.indexOf(STOCK, at + 1) < 0;
        if (!said) {
            said = true;
            System.out.println("[PZ Butter Viewpoint] packLampFix " + (once ? "on" : "NOT applied: the lamp line changed"));
        }
        return once ? text.substring(0, at) + EDIT + text.substring(at + STOCK.length()) : text;
    }
}
