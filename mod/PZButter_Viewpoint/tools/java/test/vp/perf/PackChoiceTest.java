package vp.perf;

import java.util.Set;

public class PackChoiceTest {
    public static void main(String[] args) throws Exception {
        T.check(PackChoice.ring(5, false, true, true, 2, false) == -1 && PackChoice.ring(5, true, false, true, 2, false) == -1, "voxel models or packs off: -1");
        T.check(PackChoice.ring(0, true, true, true, 0, false) == 2 && PackChoice.ring(-1, true, true, true, 4, false) == 6, "Low preset keeps models: 2..6 by GPU tier");
        T.check(PackChoice.ring(0, true, true, false, 4, false) == 0, "no packs: Viewpoint's value");
        T.check(PackChoice.ring(5, true, true, true, 4, false) == 5, "a positive ring is left alone");
        T.check(PackChoice.ring(5, true, true, true, 4, true) == 4 && PackChoice.ring(2, true, true, true, 4, true) == 2, "heavy pressure: one lower, floor 2");
        Set<String> off = PackChoice.parse(" a/x || b/* ||");
        T.check(PackChoice.disabled(off, "a", "x") && !PackChoice.disabled(off, "a", "y") && PackChoice.disabled(off, "b", "z"), "pack and whole-mod keys");
        if (Class.forName("viewpoint.packs.ModelPacks") != null) PackChoice.bind();
        System.out.println("PackChoiceTest ok");
    }
}
