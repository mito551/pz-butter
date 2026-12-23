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
        assert SkullyNear.near(all, 10, 0, 9).equals(List.of(z[0], z[3])) : "the edge counts as near, a zombie without a player target does not";
        assert !Callbacks.from("x", SkullyNear.READ) : "not a function of the mod";
    }
}
