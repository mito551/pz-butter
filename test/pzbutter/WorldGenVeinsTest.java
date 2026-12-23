package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** worldGenVeinsHoist: oracle (same veins, same order as the game's two loops), probe (the patched method still looks like this). */
public final class WorldGenVeinsTest {
    public static void run() throws Exception {
        List<String> stock = new ArrayList<>();
        for (int px = -10; px <= 10; px++)
            for (int py = -10; py <= 10; py++) stock.addAll(at(5 + px, -3 + py));
        assert stock.equals(WorldGenVeins.collect(WorldGenVeinsTest::at, 5, -3)) : "order";
        var c = Class.forName("zombie.iso.worldgen.WorldGenChunk", false, ClassLoader.getSystemClassLoader());
        assert java.util.Arrays.stream(c.getDeclaredMethods()).filter(m -> m.getName().equals("applyOreVeins") && m.getParameterCount() == 10).count() == 1;
        assert c.getDeclaredField("veins") != null && c.getDeclaredField("wgTile") != null;
        System.out.println("WorldGenVeinsTest ok");
    }

    private static List<String> at(int x, int y) { return (x + y) % 3 == 0 ? List.of() : List.of(x + "," + y); }
}
