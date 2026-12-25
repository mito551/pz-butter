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
        sameAsReadLine();
        sameAcrossBuffers();
        fastOnTheGamesStream();
    }

    /** R-LOSZ: the game hands an unbuffered DataInputStream(FileInputStream); reading it byte by byte took 6.2 s for the 3.8 MB base map. */
    private static void fastOnTheGamesStream() {
        try {
            java.nio.file.Path f = java.nio.file.Files.createTempFile("los-zones", ".lua");
            try {
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < 40_000; i++) b.append("  { name = \"\", type = \"").append(i % 7 == 0 ? "Forest" : "Nav").append("\", x = ").append(i).append(", y = 2, z = 0, width = 3, height = 4 },\n");
                java.nio.file.Files.writeString(f, b, StandardCharsets.ISO_8859_1);
                long t0 = System.nanoTime();
                int[] total = new int[1];
                List<String> kept;
                try (DataInputStream in = new DataInputStream(new java.io.FileInputStream(f.toFile()))) { kept = LosZones.keep(in, total); }
                long ms = (System.nanoTime() - t0) / 1_000_000;
                check(total[0] == 40_000 && kept.size() == 5715, "all lines read: " + total[0] + " kept " + kept.size());
                check(ms < 2000, "4 MB read in " + ms + " ms (byte-by-byte reads take seconds)");
            } finally { java.nio.file.Files.deleteIfExists(f); }
        } catch (java.io.IOException e) { throw new AssertionError(e); }
    }

    /** keep() splits and decodes lines exactly as the game's DataInputStream.readLine does (\n, \r, \r\n, bytes 128-255), on fresh random input. */
    @SuppressWarnings("deprecation")
    private static void sameAsReadLine() {
        long seed = System.nanoTime();
        java.util.Random r = new java.util.Random(seed);
        String[] parts = { "type = \"Forest\"", "type = \"DeepForest\"", "type = \"TownZone\"", "type = \"Nav\"", " x = 1", "\u00e9", "\n", "\r", "\r\n", "\n\n" };
        for (int round = 0; round < 300; round++) {
            StringBuilder b = new StringBuilder();
            for (int i = 0, n = r.nextInt(60); i < n; i++) b.append(parts[r.nextInt(parts.length)]);
            byte[] bytes = b.toString().getBytes(StandardCharsets.ISO_8859_1);
            List<String> want = new java.util.ArrayList<>();
            try {
                DataInputStream ref = new DataInputStream(new ByteArrayInputStream(bytes));
                for (String line; (line = ref.readLine()) != null; ) {
                    if (line.contains("type = \"Forest\"") || line.contains("type = \"DeepForest\"") || line.contains("type = \"TownZone\"")) want.add(line);
                }
            } catch (java.io.IOException e) { throw new AssertionError(e); }
            int[] total = new int[1];
            List<String> got = LosZones.keep(new DataInputStream(new ByteArrayInputStream(bytes)), total);
            check(got.equals(want), "same lines as readLine, seed " + seed + " round " + round + ": " + got + " vs " + want);
        }
    }

    /** Files of several buffers with every kind of line end, a line longer than a buffer, and streams that hand out the file in pieces; the line count too. */
    @SuppressWarnings("deprecation")
    private static void sameAcrossBuffers() {
        long seed = System.nanoTime();
        java.util.Random r = new java.util.Random(seed);
        String[] parts = { "{ type = \"Forest\", x = 1 }", "type = \"DeepForest\"", "type = \"TownZone\"", "type = \"Nav\"", "FFZZ", "GG[[", "\u000b", "\f", "\u00e9", "\n", "\r", "\r\n", "\n\n" };
        for (int round = 0; round < 24; round++) {
            StringBuilder b = new StringBuilder();
            int size = round % 3 == 0 ? r.nextInt(3000) : 100_000 + r.nextInt(400_000);
            if (round % 6 == 1) b.append("x".repeat(200_000));   // longer than the buffer
            while (b.length() < size) b.append(parts[r.nextInt(parts.length)]);
            byte[] bytes = b.toString().getBytes(StandardCharsets.ISO_8859_1);
            for (int cut : new int[] {(1 << 17) - 1, 1 << 17}) if (round % 4 == 2 && cut + 1 < bytes.length) { bytes[cut - 1] = '\r'; bytes[cut] = '\n'; }   // \r\n on the seam
            List<String> want = new java.util.ArrayList<>();
            int lines = 0;
            try {
                DataInputStream ref = new DataInputStream(new ByteArrayInputStream(bytes));
                for (String line; (line = ref.readLine()) != null; lines++)
                    if (line.contains("type = \"Forest\"") || line.contains("type = \"DeepForest\"") || line.contains("type = \"TownZone\"")) want.add(line);
            } catch (java.io.IOException e) { throw new AssertionError(e); }
            int piece = round % 2 == 0 ? Integer.MAX_VALUE : 1 + r.nextInt(5000);
            java.io.InputStream in = new ByteArrayInputStream(bytes) {
                @Override public synchronized int read(byte[] to, int off, int len) { return super.read(to, off, Math.min(len, piece)); }
            };
            int[] total = new int[1];
            List<String> got = LosZones.keep(new DataInputStream(in), total);
            check(got.equals(want), "same lines, seed " + seed + " round " + round + " pieces of " + piece + ": " + got.size() + " of " + want.size());
            check(total[0] == lines, "same number of lines, seed " + seed + " round " + round + " pieces of " + piece + ": " + total[0] + " of " + lines);
        }
    }

    private static DataInputStream stream(String s) {
        return new DataInputStream(new ByteArrayInputStream(s.getBytes(StandardCharsets.ISO_8859_1)));
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("LosZonesTest: " + what); }
}
