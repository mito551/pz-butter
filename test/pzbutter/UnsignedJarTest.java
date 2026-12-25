package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.jar.JarFile;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** aotCache: the copy of a signed jar without its signature holds every other entry byte for byte, whichever way it is read. */
final class UnsignedJarTest {
    static void run() throws Exception {
        Path d = Files.createTempDirectory("unsigned");
        try {
            long seed = System.nanoTime();
            Random r = new Random(seed);
            for (int round = 0; round < 25; round++) strips(d, r, "seed " + seed + " round " + round);
        } finally {
            try (var w = Files.walk(d)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
        System.out.println("UnsignedJarTest ok");
    }

    private static void strips(Path d, Random r, String what) throws Exception {
        Path src = d.resolve("g.jar"), dst = d.resolve("copy/g-unsigned.jar");
        Map<String, byte[]> want = new LinkedHashMap<>();
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(src))) {
            StringBuilder mf = new StringBuilder("Manifest-Version: 1.0\r\nMain-Class: zombie.GameWindow\r\n\r\n");
            for (int i = 0; i < 300; i++) mf.append("Name: a/C").append(i).append(".class\r\nSHA-256-Digest: AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=\r\n\r\n");
            boolean last = r.nextBoolean();
            if (!last) put(z, r, "META-INF/MANIFEST.MF", mf.toString().getBytes());
            put(z, r, "META-INF/G.SF", new byte[r.nextInt(5000)]);
            put(z, r, "META-INF/G.RSA", new byte[r.nextInt(5000)]);
            for (int i = r.nextInt(60); i >= 0; i--) {
                String n = switch (r.nextInt(6)) { case 0 -> "META-INF/services/s" + i; case 1 -> "META-INF/versions/9/x" + i + ".SF"; case 2 -> "\u00fc/\u6f22" + i + ".txt"; case 3 -> "dir" + i + "/"; default -> "a/C" + i + ".class"; };
                byte[] b = new byte[n.endsWith("/") ? 0 : r.nextInt(4) == 0 ? 0 : r.nextInt(40_000)];
                if (r.nextBoolean()) r.nextBytes(b);   // else zeros: packs well
                put(z, r, n, b);
                want.put(n, b);
            }
            if (last) put(z, r, "META-INF/MANIFEST.MF", mf.toString().getBytes());
            if (r.nextBoolean()) z.setComment("a comment of the jar");
        }
        check(UnsignedJar.usable(src, dst, null), what + ": built");
        Map<String, byte[]> got = new LinkedHashMap<>(), streamed = new LinkedHashMap<>();
        try (JarFile j = new JarFile(dst.toFile())) {
            check("zombie.GameWindow".equals(j.getManifest().getMainAttributes().getValue("Main-Class")) && j.getManifest().getEntries().isEmpty(), what + ": the manifest keeps its head and loses the digests");
            for (var e = j.entries(); e.hasMoreElements(); ) { ZipEntry x = e.nextElement(); got.put(x.getName(), j.getInputStream(x).readAllBytes()); }
        }
        try (ZipInputStream z = new ZipInputStream(Files.newInputStream(dst))) {   // reads the entries' own headers, not the directory at the end
            for (ZipEntry x; (x = z.getNextEntry()) != null; ) streamed.put(x.getName(), z.readAllBytes());
        }
        for (var seen : List.of(got, streamed)) {
            check(seen.remove("META-INF/MANIFEST.MF") != null, what + ": manifest there");
            check(new ArrayList<>(seen.keySet()).equals(new ArrayList<>(want.keySet())), what + ": the same entries in the same order: " + seen.keySet() + " for " + want.keySet());
            for (var e : want.entrySet()) check(Arrays.equals(e.getValue(), seen.get(e.getKey())), what + ": " + e.getKey());
        }
    }

    private static void put(ZipOutputStream z, Random r, String name, byte[] b) throws Exception {
        ZipEntry e = new ZipEntry(name);
        if (r.nextInt(3) == 0) {   // stored: sizes in the entry's own header; packed entries have them behind the data
            CRC32 crc = new CRC32();
            crc.update(b);
            e.setMethod(ZipEntry.STORED);
            e.setSize(b.length);
            e.setCrc(crc.getValue());
        }
        if (r.nextInt(4) == 0) e.setComment("c");
        if (r.nextInt(4) == 0) e.setExtra(new byte[] {0x34, 0x12, 2, 0, 1, 2});
        z.putNextEntry(e);
        z.write(b);
        z.closeEntry();
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("unsignedJar: " + what); }
}
