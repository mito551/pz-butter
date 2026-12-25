package pzbutter;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.Inflater;

/**
 * aotUnsigned: a copy of the game jar without its signature files. The JVM never puts a class of a signed jar into an AOT cache, so the
 * signed game jar leaves the whole game out of it; the copy lets the cache hold them. The copy is rebuilt when the game jar changes, but
 * never under a JVM that runs from it (that session keeps the old classes; see {@link #usable}).
 */
final class UnsignedJar {
    private UnsignedJar() {}

    static boolean isSignatureFile(String entry) {
        int len = entry.length();
        if (len < 13) return false;
        if (!entry.regionMatches(true, 0, "META-INF/", 0, 9)) return false;
        if (entry.indexOf('/', 9) >= 0) return false;
        return entry.regionMatches(true, len - 3, ".SF", 0, 3)
            || entry.regionMatches(true, len - 3, ".EC", 0, 3)
            || entry.regionMatches(true, len - 4, ".RSA", 0, 4)
            || entry.regionMatches(true, len - 4, ".DSA", 0, 4);
    }

    /** The classpath with the game jar entry (the stock relative name) replaced by the copy. */
    static String swap(String cp, String gameJarName, Path copy) {
        List<String> out = new ArrayList<>();
        for (String v : cp.split(java.util.regex.Pattern.quote(File.pathSeparator))) out.add(v.equals(gameJarName) ? copy.toString() : v);
        return String.join(File.pathSeparator, out);
    }

    /**
     * Main-section headers only: the signed jar's 3 MB of per-entry digests stall HotSpot's AOT manifest parser for about 46 s.
     * Slices raw at the first blank line before parsing so the 3 MB of per-entry digests are never tokenized.
     */
    static byte[] cleanManifest(byte[] raw) {
        int mainLen = mainSectionLength(raw);
        var dst = new java.util.jar.Manifest();
        try {
            dst.getMainAttributes().putAll(new java.util.jar.Manifest(new ByteArrayInputStream(raw, 0, mainLen)).getMainAttributes());
        } catch (IOException e) {
            Log.say("aotCache: the game jar's manifest does not parse, replaced: " + e);
        }
        dst.getMainAttributes().putIfAbsent(java.util.jar.Attributes.Name.MANIFEST_VERSION, "1.0");   // without it write() drops every header
        var out = new ByteArrayOutputStream(256);
        try { dst.write(out); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        return out.toByteArray();
    }

    /** Byte length covering the manifest's main section up to (and including) the terminating blank line. */
    private static int mainSectionLength(byte[] raw) {
        int n = raw.length;
        for (int i = 0; i < n; i++) {
            byte b = raw[i];
            if (b == '\n') {
                if (i + 1 < n && raw[i + 1] == '\n') return i + 2;
                if (i + 2 < n && raw[i + 1] == '\r' && raw[i + 2] == '\n') return i + 3;
            } else if (b == '\r') {
                if (i + 1 < n && raw[i + 1] == '\n') {
                    if (i + 2 < n && raw[i + 2] == '\n') return i + 3;
                    if (i + 3 < n && raw[i + 2] == '\r' && raw[i + 3] == '\n') return i + 4;
                    i++;
                } else if (i + 1 < n && raw[i + 1] == '\r') {
                    return i + 2;
                }
            }
        }
        return n;
    }

    /** v2: the manifest is cleaned too, so a copy made before that is rebuilt. */
    private static String stampValue(Path src) { return "v2|" + JvmFlags.fingerprint(src); }

    private static Path stamp(Path copy) { return copy.resolveSibling(copy.getFileName() + ".src"); }

    private static boolean built(Path src, Path copy) throws IOException {
        return Files.isRegularFile(copy) && Files.isRegularFile(stamp(copy)) && Files.readString(stamp(copy)).equals(stampValue(src));
    }

    private static final int SIG_LOC = 0x04034b50;
    private static final int SIG_CEN = 0x02014b50;
    private static final int SIG_END = 0x06054b50;

    private static int getU16(byte[] a, int i) { return (a[i] & 0xFF) | ((a[i + 1] & 0xFF) << 8); }
    private static int getI32(byte[] a, int i) { return (a[i] & 0xFF) | ((a[i + 1] & 0xFF) << 8) | ((a[i + 2] & 0xFF) << 16) | ((a[i + 3] & 0xFF) << 24); }

    /**
     * Single-pass in-memory raw ZIP strip: reads src once, copies every non-signature entry's Local File Header + raw
     * compressed bytes verbatim into a 256 KiB BufferedOutputStream (zero per-entry syscalls, zero decompression/recompression),
     * replaces META-INF/MANIFEST.MF with cleanManifest(), and writes updated CD + EOCD. Falls back to ZipFS for ZIP64/huge files.
     */
    private static boolean stripRawZip(Path src, Path tmp) throws IOException {
        long fileSize = Files.size(src);
        if (fileSize < 22 || fileSize > 256L * 1024 * 1024) return false;
        byte[] data = Files.readAllBytes(src);
        int n = data.length;
        int eocdOff = -1;
        int minSearch = Math.max(0, n - 65557);
        for (int i = n - 22; i >= minSearch; i--) {
            if (getI32(data, i) == SIG_END && i + 22 + getU16(data, i + 20) == n) {
                eocdOff = i;
                break;
            }
        }
        if (eocdOff < 0) return false;
        int diskNum = getU16(data, eocdOff + 4);
        int cdDisk = getU16(data, eocdOff + 6);
        int entryCount = getU16(data, eocdOff + 10);
        int cdSize = getI32(data, eocdOff + 12);
        int cdOffset = getI32(data, eocdOff + 16);
        if (diskNum != 0 || cdDisk != 0 || entryCount == 0xFFFF || cdSize < 0 || cdOffset < 0 || cdOffset + cdSize > n) {
            return false;
        }

        ByteArrayOutputStream newCd = new ByteArrayOutputStream(cdSize);
        byte[] locPatch = new byte[30];
        ByteBuffer locBuf = ByteBuffer.wrap(locPatch).order(ByteOrder.LITTLE_ENDIAN);

        try (BufferedOutputStream out = new BufferedOutputStream(Files.newOutputStream(tmp), 262144)) {
            int outPos = 0;
            int keptCount = 0;
            int pos = cdOffset;
            int cdEnd = cdOffset + cdSize;
            for (int i = 0; i < entryCount; i++) {
                if (pos + 46 > cdEnd || getI32(data, pos) != SIG_CEN) return false;
                int gpFlag = getU16(data, pos + 8);
                int method = getU16(data, pos + 10);
                int crc32 = getI32(data, pos + 16);
                int compSize = getI32(data, pos + 20);
                int uncompSize = getI32(data, pos + 24);
                int nameLen = getU16(data, pos + 28);
                int extraLen = getU16(data, pos + 30);
                int commentLen = getU16(data, pos + 32);
                int locOff = getI32(data, pos + 42);
                int entryRecLen = 46 + nameLen + extraLen + commentLen;
                if (pos + entryRecLen > cdEnd || compSize < 0 || uncompSize < 0 || locOff < 0 || locOff + 30 > n) return false;

                // Fast check: only META-INF/ entries can be signatures or MANIFEST.MF
                boolean isMeta = nameLen >= 9 && (data[pos + 46] == 'M' || data[pos + 46] == 'm')
                    && data[pos + 54] == '/';
                if (isMeta) {
                    String name = new String(data, pos + 46, nameLen, StandardCharsets.UTF_8);
                    if (isSignatureFile(name)) {
                        pos += entryRecLen;
                        continue;
                    }
                    if (name.equals("META-INF/MANIFEST.MF")) {
                        if (getI32(data, locOff) != SIG_LOC) return false;
                        int lNameLen = getU16(data, locOff + 26);
                        int lExtraLen = getU16(data, locOff + 28);
                        int dataOff = locOff + 30 + lNameLen + lExtraLen;
                        if (dataOff + compSize > n) return false;
                        byte[] rawMf;
                        if (method == 0) {
                            rawMf = java.util.Arrays.copyOfRange(data, dataOff, dataOff + compSize);
                        } else if (method == 8) {
                            rawMf = inflate(data, dataOff, compSize, uncompSize);
                        } else {
                            return false;
                        }
                        byte[] clean = cleanManifest(rawMf);
                        CRC32 crc = new CRC32();
                        crc.update(clean);
                        int crcVal = (int) crc.getValue();
                        byte[] nameBytes = "META-INF/MANIFEST.MF".getBytes(StandardCharsets.UTF_8);

                        ByteBuffer mfLoc = ByteBuffer.allocate(30 + nameBytes.length).order(ByteOrder.LITTLE_ENDIAN);
                        mfLoc.putInt(SIG_LOC).putShort((short) 20).putShort((short) 0).putShort((short) 0)
                             .putShort((short) getU16(data, pos + 12)).putShort((short) getU16(data, pos + 14))
                             .putInt(crcVal).putInt(clean.length).putInt(clean.length)
                             .putShort((short) nameBytes.length).putShort((short) 0).put(nameBytes);
                        out.write(mfLoc.array());
                        out.write(clean);

                        ByteBuffer mfCen = ByteBuffer.allocate(46 + nameBytes.length).order(ByteOrder.LITTLE_ENDIAN);
                        mfCen.putInt(SIG_CEN).putShort((short) 20).putShort((short) 20).putShort((short) 0).putShort((short) 0)
                             .putShort((short) getU16(data, pos + 12)).putShort((short) getU16(data, pos + 14))
                             .putInt(crcVal).putInt(clean.length).putInt(clean.length)
                             .putShort((short) nameBytes.length).putShort((short) 0).putShort((short) 0)
                             .putShort((short) 0).putShort((short) 0).putInt(0).putInt(outPos).put(nameBytes);
                        newCd.write(mfCen.array());

                        outPos += 30 + nameBytes.length + clean.length;
                        keptCount++;
                        pos += entryRecLen;
                        continue;
                    }
                }

                if (getI32(data, locOff) != SIG_LOC) return false;
                int lNameLen = getU16(data, locOff + 26);
                int lExtraLen = getU16(data, locOff + 28);
                int totalEntryLen = 30 + lNameLen + lExtraLen + compSize;
                if (locOff + totalEntryLen > n) return false;

                if ((gpFlag & 8) != 0) {
                    System.arraycopy(data, locOff, locPatch, 0, 30);
                    locBuf.putShort(6, (short) (gpFlag & ~8));
                    locBuf.putInt(14, crc32);
                    locBuf.putInt(18, compSize);
                    locBuf.putInt(22, uncompSize);
                    out.write(locPatch, 0, 30);
                    out.write(data, locOff + 30, totalEntryLen - 30);
                } else {
                    out.write(data, locOff, totalEntryLen);
                }

                // Patch CD record in-place (we own data[])
                if ((gpFlag & 8) != 0) {
                    int nf = gpFlag & ~8;
                    data[pos + 8] = (byte) nf;
                    data[pos + 9] = (byte) (nf >>> 8);
                }
                data[pos + 42] = (byte) outPos;
                data[pos + 43] = (byte) (outPos >>> 8);
                data[pos + 44] = (byte) (outPos >>> 16);
                data[pos + 45] = (byte) (outPos >>> 24);
                newCd.write(data, pos, entryRecLen);

                outPos += totalEntryLen;
                keptCount++;
                pos += entryRecLen;
            }

            byte[] finalCd = newCd.toByteArray();
            out.write(finalCd);

            ByteBuffer eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
            eocd.putInt(SIG_END).putShort((short) 0).putShort((short) 0)
                .putShort((short) keptCount).putShort((short) keptCount)
                .putInt(finalCd.length).putInt(outPos).putShort((short) 0);
            out.write(eocd.array());
        }
        return true;
    }

    private static byte[] inflate(byte[] src, int off, int len, int expectedLen) throws IOException {
        Inflater inf = new Inflater(true);
        try {
            inf.setInput(src, off, len);
            byte[] out = new byte[Math.max(expectedLen, 256)];
            ByteArrayOutputStream baos = null;
            int w = 0;
            while (!inf.finished()) {
                int r = inf.inflate(out, w, out.length - w);
                if (r == 0) {
                    if (inf.needsInput() || inf.needsDictionary()) break;
                    if (baos == null) baos = new ByteArrayOutputStream(out.length * 2);
                    baos.write(out, 0, w);
                    w = 0;
                } else {
                    w += r;
                    if (w == out.length && !inf.finished()) {
                        if (baos == null) baos = new ByteArrayOutputStream(out.length * 2);
                        baos.write(out, 0, w);
                        w = 0;
                    }
                }
            }
            if (baos != null) {
                baos.write(out, 0, w);
                return baos.toByteArray();
            }
            return w == out.length ? out : java.util.Arrays.copyOf(out, w);
        } catch (java.util.zip.DataFormatException e) {
            throw new IOException("corrupt deflate stream", e);
        } finally {
            inf.end();
        }
    }

    /**
     * True when the copy matches the game jar now. runningCp is this JVM's java.class.path: when it already runs from the copy a stale copy
     * is not replaced (the JVM holds it) and the answer is false, which sends the launcher json back to the stock form for the next launch.
     * Otherwise a missing or stale copy is built (single-pass raw zip strip, falling back to ZipFS for ZIP64 archives).
     */
    static boolean usable(Path src, Path copy, String runningCp) {
        Path tmp = copy.resolveSibling(copy.getFileName() + ".tmp");
        try {
            if (built(src, copy)) return true;
            if (runningCp != null && runningCp.contains(copy.toString())) {
                Log.say("aotCache: the game jar changed since the unsigned copy was made; this session runs the old copy, the next launch rebuilds it");
                return false;
            }
            Files.createDirectories(copy.getParent());
            if (!stripRawZip(src, tmp)) {
                Files.copy(src, tmp, StandardCopyOption.REPLACE_EXISTING);
                try (var fs = FileSystems.newFileSystem(tmp, Map.<String, Object>of())) {
                    List<Path> sig = new ArrayList<>();
                    try (var s = Files.list(fs.getPath("META-INF"))) { s.filter(p -> isSignatureFile("META-INF/" + p.getFileName())).forEach(sig::add); }
                    for (Path p : sig) Files.delete(p);
                    Path mf = fs.getPath("META-INF/MANIFEST.MF");
                    if (Files.isRegularFile(mf)) Files.write(mf, cleanManifest(Files.readAllBytes(mf)));
                }
            }
            Files.move(tmp, copy, StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(stamp(copy), stampValue(src));
            Log.say("aotCache: unsigned copy of the game jar made");
            return true;
        } catch (Throwable t) {
            try { Files.deleteIfExists(tmp); } catch (Throwable ignored) {}
            Log.say("aotCache: unsigned copy failed: " + t);
            return false;
        }
    }
}
