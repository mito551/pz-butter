package pzbutter;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.zip.Deflater;

/**
 * Builds one unified, unsigned, STORED (uncompressed) JVM bytecode jar combining:
 *  1. Post-weave class overrides (PZ Butter + ZombieBuddy advice + LuaJit runtime + optional pz-luajit shadows)
 *  2. Untouched game classes/resources from projectzomboid.jar (signatures stripped, clean 93-byte MANIFEST.MF)
 *  3. Approved non-self-locating Java mod jars (merging META-INF/services/*, skipping signatures/module-info)
 *
 * Self-locating mod jars (classes reading getProtectionDomain().getCodeSource() to find sibling mod files) stay
 * separate on the launcher classpath so their code-source lookups remain exact. Baked Lua joins later, through copyWithAdditions.
 */
final class WovenUnified {
    private WovenUnified() {}

    record Result(Set<Path> mergedModJars, List<Path> separateModJars, int entryCount) {}

    private static final byte[] GET_CODE_SOURCE = "getCodeSource".getBytes(StandardCharsets.US_ASCII);

    private static boolean containsBytes(byte[] hay, byte[] needle) {
        int lim = hay.length - needle.length;
        if (lim < 0) return false;
        byte first = needle[0];
        outer: for (int i = 0; i <= lim; i++) {
            if (hay[i] != first) continue;
            for (int j = 1; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return true;
        }
        return false;
    }

    /** True if any class in {@code jar} calls getCodeSource (mod locates its own folder via ProtectionDomain). */
    static boolean isSelfLocatingJar(Path jar) {
        try (var jf = new JarFile(jar.toFile(), false)) {
            for (var en = jf.entries(); en.hasMoreElements(); ) {
                JarEntry e = en.nextElement();
                if (!e.getName().endsWith(".class")) continue;
                byte[] b;
                try (InputStream in = jf.getInputStream(e)) { b = in.readAllBytes(); }
                if (containsBytes(b, GET_CODE_SOURCE)) return true;
            }
        } catch (Throwable t) {
            return true;   // fail safe: keep separate if unreadable
        }
        return false;
    }

    /**
     * Writes a unified STORED jar to {@code outJar} atomically via {@code .part}.
     * Precedence: wovenOverrides > gameJar > safeModJars.
     */
    static Result build(
            Path outJar,
            Path gameJar,
            Map<String, byte[]> wovenOverrides,
            Collection<Path> candidateModJars) throws IOException {
        Files.createDirectories(outJar.getParent());
        Path part = outJar.resolveSibling(outJar.getFileName() + ".part");

        Set<Path> mergedMods = new LinkedHashSet<>();
        List<Path> separateMods = new ArrayList<>();
        if (candidateModJars != null) {
            for (Path m : candidateModJars) {
                if (m == null || !Files.isRegularFile(m)) continue;
                if (isSelfLocatingJar(m)) separateMods.add(m);
                else mergedMods.add(m);
            }
        }

        Set<String> written = new HashSet<>(32768);
        Map<String, StringBuilder> services = new LinkedHashMap<>();
        int count = 0;
        byte[] buf = new byte[1 << 16];

        try (var out = new JarOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(part), 256 * 1024))) {
            var crc = new java.util.zip.CRC32();

            // 1. Clean manifest first (93 bytes — avoids HotSpot 25's 46s CDS/AOT manifest parser stall)
            byte[] cleanMf = readCleanManifest(gameJar);
            writeBytes(out, "META-INF/MANIFEST.MF", cleanMf, crc);
            written.add("META-INF/MANIFEST.MF");
            count++;

            // 2. Post-weave class overrides (internal name -> bytes)
            if (wovenOverrides != null) {
                for (var e : new TreeMap<>(wovenOverrides).entrySet()) {
                    String entryName = e.getKey().endsWith(".class") ? e.getKey() : e.getKey() + ".class";
                    if (claim(written, entryName)) {
                        writeBytes(out, entryName, e.getValue(), crc);
                        count++;
                    }
                }
            }

            // 3. Stock game jar (signatures stripped, clean manifest already written, woven classes skipped)
            if (gameJar != null && Files.isRegularFile(gameJar)) {
                count += copyJar(gameJar, out, written, services, buf, false);
            }

            // 4. Safe approved Java mod jars (module-info skipped, META-INF/services merged)
            for (Path modJar : mergedMods) {
                count += copyJar(modJar, out, written, services, buf, true);
            }

            // 5. Merged META-INF/services/* providers
            for (var e : services.entrySet()) {
                if (written.add(e.getKey())) {
                    writeBytes(out, e.getKey(), e.getValue().toString().getBytes(StandardCharsets.UTF_8), crc);
                    count++;
                }
            }
        } catch (IOException | RuntimeException e) {
            try { Files.deleteIfExists(part); } catch (IOException ignored) { }
            throw e;
        }

        Files.move(part, outJar, StandardCopyOption.REPLACE_EXISTING);
        return new Result(mergedMods, separateMods, count);
    }

    /**
     * Takes the name of a class we write, and the names of its copies for newer Java versions: the class loader prefers such a copy, so LWJGL's
     * MemoryUtil (META-INF/versions/25) ran without our rewrite and every texture was read through memory segments.
     */
    private static boolean claim(Set<String> written, String entry) {
        if (entry.endsWith(".class")) for (int v = 9; v <= Runtime.version().feature(); v++) written.add("META-INF/versions/" + v + "/" + entry);
        return written.add(entry);
    }

    /** Copies all existing entries from {@code runningJar} into {@code nextJar} with {@code addEntries} added/replaced (ping-pong safe for Windows/Proton). */
    static void copyWithAdditions(Path runningJar, Path nextJar, Map<String, byte[]> addEntries, Set<String> dropEntries) throws IOException {
        Files.createDirectories(nextJar.getParent());
        Path part = nextJar.resolveSibling(nextJar.getFileName() + ".part");
        Set<String> written = new HashSet<>(32768);
        byte[] buf = new byte[1 << 16];
        try (var out = new JarOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(part), 256 * 1024));
             var jf = new JarFile(runningJar.toFile(), false)) {
            var crc = new java.util.zip.CRC32();
            // Write new/updated entries first so they override existing ones cleanly
            if (addEntries != null) {
                for (var e : new TreeMap<>(addEntries).entrySet()) {
                    String name = e.getKey();
                    if (claim(written, name)) writeBytes(out, name, e.getValue(), crc);
                }
            }
            for (var en = jf.entries(); en.hasMoreElements(); ) {
                JarEntry e = en.nextElement();
                String name = e.getName();
                if (e.isDirectory() || (dropEntries != null && dropEntries.contains(name)) || !written.add(name)) continue;
                copyEntry(jf, e, out, buf);
            }
        } catch (IOException | RuntimeException e) {
            try { Files.deleteIfExists(part); } catch (IOException ignored) { }
            throw e;
        }
        Files.move(part, nextJar, StandardCopyOption.REPLACE_EXISTING);
    }

    private static byte[] readCleanManifest(Path gameJar) {
        if (gameJar != null && Files.isRegularFile(gameJar)) {
            try (var jf = new JarFile(gameJar.toFile(), false)) {
                JarEntry mf = jf.getJarEntry("META-INF/MANIFEST.MF");
                if (mf != null) {
                    try (InputStream in = jf.getInputStream(mf)) {
                        return UnsignedJar.cleanManifest(in.readAllBytes());
                    }
                }
            } catch (IOException ignored) { }
        }
        return "Manifest-Version: 1.0\r\n\r\n".getBytes(StandardCharsets.UTF_8);
    }

    private static int copyJar(Path jar, JarOutputStream out, Set<String> written, Map<String, StringBuilder> services, byte[] buf, boolean isMod) throws IOException {
        int added = 0;
        try (var jf = new JarFile(jar.toFile(), false)) {
            for (var en = jf.entries(); en.hasMoreElements(); ) {
                JarEntry e = en.nextElement();
                String name = e.getName();
                if (e.isDirectory() || UnsignedJar.isSignatureFile(name)) continue;
                String upper = name.toUpperCase(Locale.ROOT);
                if (upper.equals("META-INF/MANIFEST.MF")) continue;
                if (isMod && (name.equals("module-info.class") || name.endsWith("/module-info.class"))) continue;
                if (name.startsWith("META-INF/services/") && name.length() > "META-INF/services/".length()) {
                    try (InputStream in = jf.getInputStream(e)) {
                        String text = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
                        if (!text.isEmpty()) {
                            StringBuilder sb = services.computeIfAbsent(name, k -> new StringBuilder());
                            if (sb.length() > 0) sb.append('\n');
                            sb.append(text);
                        }
                    }
                    continue;
                }
                if (!written.add(name)) continue;
                copyEntry(jf, e, out, buf);
                added++;
            }
        }
        return added;
    }

    private static void copyEntry(JarFile from, JarEntry e, JarOutputStream out, byte[] buf) throws IOException {
        JarEntry je = new JarEntry(e.getName());
        long sz = e.getSize(), crcVal = e.getCrc();
        if (sz >= 0 && crcVal >= 0) {
            je.setMethod(JarEntry.STORED);
            je.setSize(sz);
            je.setCrc(crcVal);
        }
        out.putNextEntry(je);
        try (InputStream in = from.getInputStream(e)) {
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        }
        out.closeEntry();
    }

    private static void writeBytes(JarOutputStream out, String entryName, byte[] data, java.util.zip.CRC32 crc) throws IOException {
        JarEntry je = new JarEntry(entryName);
        je.setMethod(JarEntry.STORED);
        je.setSize(data.length);
        crc.reset();
        crc.update(data);
        je.setCrc(crc.getValue());
        out.putNextEntry(je);
        out.write(data);
        out.closeEntry();
    }
}
