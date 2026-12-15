package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;
import net.bytebuddy.asm.Advice;

/**
 * ZF 5.3 (C-263): Viewpoint's {@code LightLayout.neighbour(index, direction)} splits the index with four divisions (remainder and quotient by the
 * width, again by the height, then once by width times height), adds the layout's origin, and {@code index()} subtracts the origin again before
 * its bounds test. This patch splits with two divisions and tests the local coordinates directly; the answer is the same for every int,
 * since nested truncating divisions by positive sizes equal the single division by their product. Held (off): {@code overrides=+vp.lightNeighbour}.
 */
@Uses({"modViewpoint"})
@On(Threads.Kind.ANY)
public final class VpLightNeighbour {
    private VpLightNeighbour() {}

    public static final AddonGate GATE = AddonGate.held(Addons.VP, "lightNeighbour");

    @Patch(className = "viewpoint.light.LightLayout", methodName = "neighbour")
    public static class Neighbour {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) int i, @Patch.Argument(1) int d,
                @Advice.FieldValue("width") int w, @Advice.FieldValue("height") int h, @Advice.FieldValue("levels") int levels,
                @Advice.FieldValue("DX") int[] dx, @Advice.FieldValue("DY") int[] dy, @Advice.FieldValue("DZ") int[] dz,
                @Patch.Local("r") int r) {
            if (!GATE.on) return false;
            int q = i / w;
            int x = i - q * w + dx[d];
            int z0 = q / h;
            int y = q - z0 * h + dy[d];
            int z = z0 + dz[d];
            r = x < 0 || y < 0 || z < 0 || x >= w || y >= h || z >= levels ? -1 : (z * h + y) * w + x;
            return true;
        }

        @Patch.OnExit
        public static void exit(@Advice.Return(readOnly = false) int ret, @Patch.Local("r") int r) {
            if (GATE.on) ret = r;
        }
    }
}
