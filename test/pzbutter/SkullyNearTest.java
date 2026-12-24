package pzbutter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;

/** The near list holds the zombies Skully's scan would keep for target and distance, in the cell's order. test/lua/skully_near_test.lua runs the mod. */
final class SkullyNearTest {
    private SkullyNearTest() {}

    static void run() throws Exception {
        var u = ModScanTest.unsafe();
        IsoPlayer me = (IsoPlayer) u.allocateInstance(IsoPlayer.class);
        IsoZombie[] z = new IsoZombie[5];
        for (int i = 0; i < z.length; i++) z[i] = (IsoZombie) u.allocateInstance(IsoZombie.class);
        var x = zombie.iso.IsoMovingObject.class.getDeclaredField("x");
        float[] at = {13f, 13.01f, 10f, 7f, 10f};
        for (int i = 0; i < z.length; i++) { u.putFloat(z[i], u.objectFieldOffset(x), at[i]); z[i].target = me; }
        z[2].target = null;
        z[4].target = z[0];   // hunts something else
        ArrayList<IsoZombie> all = new ArrayList<>(Arrays.asList(z));
        all.add(1, null);
        assert SkullyNear.near(all, 10, 0, 9, 6).equals(List.of(z[0], z[3])) : "the edge counts as near, a zombie without a player target does not";
        // more than it keeps: nearest first, and it ends once enough are in that are sure to count
        SkullyNear.stateName = s -> s == z[2] ? "ZombieOnGround" : "walktoward";
        try {
            for (IsoZombie one : z) one.target = me;   // away from 10: z0 3, z1 3.01, z2 0, z3 3, z4 0
            u.putFloat(z[4], u.objectFieldOffset(x), 11f);
            u.putFloat(z[3], u.objectFieldOffset(x), 8f);
            assert SkullyNear.near(all, 10, 0, 100, 2).equals(List.of(z[2], z[4], z[3])) : "one on the ground goes in uncounted, the rest ends at two";
            assert SkullyNear.near(all, 10, 0, 100, 5).size() == 5 : "no more than it keeps: all of them";
        } finally { SkullyNear.stateName = IsoZombie::getActionStateName; }
        assert !Callbacks.from("x", SkullyNear.READ) : "not a function of the mod";
    }
}
