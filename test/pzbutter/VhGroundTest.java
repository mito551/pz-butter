package pzbutter;

import java.util.Arrays;

/** C-570: when a point of the car needs the mod's own check, when only the ground, and when nothing at all. */
public final class VhGroundTest {
    public static void run() {
        byte[] tiles = new byte[49 * 49]; double[] height = new double[50 * 50];
        Arrays.fill(tiles, (byte) 1);
        double[] road = {1010.5, 0.3, 510.5}, wheel = {1010.5, 0.1, 510.5};
        assert ask(tiles, height, 1, road) == 2 && ask(tiles, height, 1, wheel) == 1 : "a free road: only what is low enough has to ask the ground";
        assert ask(tiles, height, 1, new double[] {1010.5, 0.2, 510.5}) == 2 : "just touching is not touching, as in the mod";
        for (int what : new int[] {0, 1 | 2, 1 | 4, 1 | 8, 1 | 16, 1 | 32}) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            int at = (10 + dz) * 49 + 10 + dx;
            tiles[at] = (byte) what;
            assert ask(tiles, height, 1, road) == 2 : "the squares are read once for each version";
            assert ask(tiles, height, 2, road) == 0 : "square kind " + what + " beside the point";
            tiles[at] = 1;
            assert ask(tiles, height, 1, road) == 2;
        }
        tiles[10 * 49 + 11] = 65;
        assert ask(tiles, height, 3, road) == 2 : "a bush stops nothing";
        for (int corner : new int[] {10 * 50 + 10, 10 * 50 + 11, 11 * 50 + 10, 11 * 50 + 11}) {
            height[corner] = 0.4;
            assert ask(tiles, height, 4 + corner, road) == 1 : "a slope: ask the ground";
            height[corner] = 0;
        }
        for (double[] p : new double[][] {{1000.5, 1, 510}, {1048.5, 1, 510}, {1010, 1, 500.5}, {1010, 1, 548.5}, {-5, 1, 510}, {1e12, 1, 510}}) assert ask(tiles, height, 3, p) == 0 : "the edge of the map";
        assert VhGround.ask(tiles, height, 3, Integer.MIN_VALUE, 500, road, 0, 0.2) == 0 : "a map that is not read yet";
        byte[] wall = new byte[49 * 49]; Arrays.fill(wall, (byte) 3);
        assert ask(wall, height, 3, road) == 0 && ask(tiles, height, 3, road) == 2 && ask(wall, height, 3, road) == 0 : "two cars, two maps";
        assert ask(new byte[9], height, 3, road) == 0 : "another mod version's map: its own check";
        VhGround.clear();
        System.out.println("VhGroundTest ok");
    }

    private static int ask(byte[] tiles, double[] height, long version, double[] p) { return VhGround.ask(tiles, height, version, 1000, 500, p, 0, 0.2); }
}
