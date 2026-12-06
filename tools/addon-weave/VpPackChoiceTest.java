package pzbutter;

import java.util.Set;

final class VpPackChoiceTest {
    public static void main(String[] args) throws Exception {
        VpT.check(VpPackChoice.ring(5, false, true, true, 2, false) == -1 && VpPackChoice.ring(5, true, false, true, 2, false) == -1, "voxel models or packs off: -1");
        VpT.check(VpPackChoice.ring(0, true, true, true, 0, false) == 2 && VpPackChoice.ring(-1, true, true, true, 4, false) == 6, "Low preset keeps models: 2..6 by GPU tier");
        VpT.check(VpPackChoice.ring(0, true, true, false, 4, false) == 0, "no packs: Viewpoint's value");
        VpT.check(VpPackChoice.ring(5, true, true, true, 4, false) == 5, "a positive ring is left alone");
        VpT.check(VpPackChoice.ring(5, true, true, true, 4, true) == 4 && VpPackChoice.ring(2, true, true, true, 4, true) == 2, "heavy pressure: one lower, floor 2");
        Set<String> off = VpPackChoice.parse(" a/x || b/* ||");
        VpT.check(VpPackChoice.disabled(off, "a", "x") && !VpPackChoice.disabled(off, "a", "y") && VpPackChoice.disabled(off, "b", "z"), "pack and whole-mod keys");
        if (Class.forName("viewpoint.packs.ModelPacks") != null) VpPackChoice.bind();
        System.out.println("PackChoiceTest ok");
    }
}
