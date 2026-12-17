package pzbutter;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** LOS-Z: keep() keeps the Forest / DeepForest / TownZone lines in file order and nothing else. */
final class LosZonesTest {
    static void run() {
        String file = String.join("\n",
                "objects = {",
                "  { name = \"\", type = \"Forest\", x = 1, y = 2, z = 0, width = 3, height = 4 },",
                "  { name = \"\", type = \"Nav\", x = 1, y = 2, z = 0, width = 3, height = 4 },",
                "  { name = \"\", type = \"ForestEdge\", x = 1, y = 2, z = 0, width = 3, height = 4 },",
                "  { name = \"\", type = \"TownZone\", x = 5, y = 6, z = 0, width = 3, height = 4 },",
                "  { name = \"\", type = \"DeepForest\", x = 7, y = 8, z = 1, width = 3, height = 4 },",
                "}");
        int[] total = new int[1];
        List<String> kept = LosZones.keep(stream(file), total);
        check(total[0] == 7, "seven lines read: " + total[0]);
        check(kept.size() == 3, "three kept: " + kept);
        check(kept.get(0).contains("\"Forest\"") && kept.get(1).contains("TownZone") && kept.get(2).contains("DeepForest"), "file order");
        check(LosZones.keep(stream(""), new int[1]).isEmpty(), "empty stream");
        check(LosZones.zoneLines("not a stream") == null, "other input: nil");
    }

    private static DataInputStream stream(String s) {
        return new DataInputStream(new ByteArrayInputStream(s.getBytes(StandardCharsets.ISO_8859_1)));
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("LosZonesTest: " + what); }
}
