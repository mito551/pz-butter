package pzbutter;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/**
 * modMegapack (0.1% tier): single-file mmap content-addressed archive (mods.pzbpack) with sorted UTF-8 key index.
 * Eliminates tens of thousands of Wine/Proton open/stat/read/close syscalls when loading mod .lua/.txt/.xml files
 * through IndieFileLoader.getStreamReader. Misses fall back cleanly to disk and enqueue files for atomic background
 * packing after boot. A file is served only while its size and date on disk are the packed ones: a mod can be updated without anything
 * else changing (the fingerprint is the constant "local" when the Workshop's list is not known).
 */
public final class ModMegapack {
    private ModMegapack() {}

    static final String INDIE_LOADER = "zombie/core/IndieFileLoader";
    static final Guard guard = new Guard("modMegapack");

    static final int MAGIC = 0x505A4250; // "PZBP"
    static final int VERSION = 2;   // 2: each entry holds its file's date
    static final int MAX_ENTRY_BYTES = 2 << 20;      // 2 MiB per text/script/lua file
    static final long MAX_PACK_BYTES = 256L << 20;   // 256 MiB archive ceiling

    static volatile Path packPath;
    private static volatile Pack activePack;
    private static final ConcurrentHashMap<String, Path> RECORDED = new ConcurrentHashMap<>();
    private static final AtomicBoolean BUILD_SCHEDULED = new AtomicBoolean();
    static final LongAdder hits = new LongAdder(), misses = new LongAdder();

    record Pack(String fingerprint, String[] keys, long[] offsets, int[] lengths, long[] dates, MappedByteBuffer mapped) {
        /** Binary searches for exact normalized key; a read-only slice, or null on a miss or when the file has changed since. */
        ByteBuffer slice(String normKey, Path file) throws IOException {
            int lo = 0, hi = keys.length - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                int cmp = keys[mid].compareTo(normKey);
                if (cmp < 0) lo = mid + 1;
                else if (cmp > 0) hi = mid - 1;
                else {
                    long off = offsets[mid];
                    int len = lengths[mid];
                    if (off < 0 || len < 0 || off + len > mapped.capacity()) return null;
                    java.nio.file.attribute.BasicFileAttributes now;
                    try { now = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class); }
                    catch (java.nio.file.NoSuchFileException gone) { return null; }
                    if (now.size() != len || now.lastModifiedTime().toMillis() != dates[mid]) return null;
                    return mapped.slice((int) off, len);
                }
            }
            return null;
        }
    }

    static void init() {
        guard.arm();
        if (!guard.on) { activePack = null; return; }
        Path p = defaultPath();
        if (Files.isRegularFile(p)) {
            Pack loaded = open(p, currentFingerprint());
            if (loaded != null) {
                activePack = loaded;
                Log.say("modMegapack: mapped " + loaded.keys().length + " files from " + p.getFileName());
            }
        }
    }

    static Path defaultPath() {
        Path p = packPath;
        if (p != null) return p;
        return Dirs.out("cache").toPath().resolve("mods.pzbpack");
    }

    static String normalize(String path) {
        if (path == null) return null;
        String s = path.replace('\\', '/');
        while (s.endsWith("/") && s.length() > 1) s = s.substring(0, s.length() - 1);
        return s.toLowerCase(java.util.Locale.ROOT);
    }

    static boolean eligible(String norm) {
        if (norm == null) return false;
        return norm.endsWith(".lua") || norm.endsWith(".txt") || norm.endsWith(".xml");
    }

    /** A file {@link #build} takes: only its miss is a reason to write the pack again. */
    static boolean packable(Path f) {
        try {
            var a = Files.readAttributes(f, java.nio.file.attribute.BasicFileAttributes.class);
            return a.isRegularFile() && a.size() > 0 && a.size() <= MAX_ENTRY_BYTES;
        } catch (IOException gone) { return false; }
    }

    static String currentFingerprint() {
        Path acf = BootSnapshot.workshopAcfPath;
        if (acf != null && Files.isRegularFile(acf)) {
            try {
                var a = Files.readAttributes(acf, java.nio.file.attribute.BasicFileAttributes.class);
                return "acf:" + a.lastModifiedTime().toMillis() + ":" + a.size();
            } catch (Throwable ignored) {}
        }
        return "local";
    }

    /** Builds a sorted single-file pack atomically from normalizedKey -> sourcePath entries. */
    static int build(Path outFile, String fingerprint, Map<String, Path> files) throws IOException {
        record Item(String key, byte[] bytes, long date) {}
        List<Item> items = new ArrayList<>(files.size());
        long totalPayload = 0L;
        for (var e : files.entrySet()) {
            Path src = e.getValue();
            if (src == null || !packable(src)) continue;
            long sz = Files.size(src);
            if (totalPayload + sz > MAX_PACK_BYTES) break;
            long date = Files.getLastModifiedTime(src).toMillis();   // before the read: a file written meanwhile keeps the older date and is not served
            byte[] data = Files.readAllBytes(src);
            items.add(new Item(e.getKey(), data, date));
            totalPayload += data.length;
        }
        if (items.isEmpty()) return 0;
        items.sort(Comparator.comparing(Item::key));

        // Layout: [MAGIC:4][VER:4][fpLen:4][fpBytes][count:4][index entries...][payload bytes...]
        byte[] fpBytes = (fingerprint == null ? "" : fingerprint).getBytes(StandardCharsets.UTF_8);
        byte[][] keyBytes = new byte[items.size()][];
        long indexSize = 0L;
        for (int i = 0; i < items.size(); i++) {
            keyBytes[i] = items.get(i).key().getBytes(StandardCharsets.UTF_8);
            indexSize += 4L + keyBytes[i].length + 8L + 4L + 8L;
        }
        long dataStart = 4L + 4L + 4L + fpBytes.length + 4L + indexSize;
        if (dataStart + totalPayload > Integer.MAX_VALUE - 16) return 0;

        Files.createDirectories(outFile.getParent());
        Path tmp = outFile.resolveSibling(outFile.getFileName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp), 65536))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(fpBytes.length);
            out.write(fpBytes);
            out.writeInt(items.size());
            long cursor = dataStart;
            for (int i = 0; i < items.size(); i++) {
                out.writeInt(keyBytes[i].length);
                out.write(keyBytes[i]);
                out.writeLong(cursor);
                int len = items.get(i).bytes().length;
                out.writeInt(len);
                out.writeLong(items.get(i).date());
                cursor += len;
            }
            for (Item it : items) out.write(it.bytes());
        }
        Files.move(tmp, outFile, StandardCopyOption.REPLACE_EXISTING);
        return items.size();
    }

    /** Memory-maps a pack file and verifies magic, version, and expectedFingerprint (if non-null). */
    static Pack open(Path file, String expectedFingerprint) {
        if (file == null || !Files.isRegularFile(file)) return null;
        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.READ)) {
            long sz = ch.size();
            if (sz < 16 || sz > Integer.MAX_VALUE) return null;
            MappedByteBuffer map = ch.map(FileChannel.MapMode.READ_ONLY, 0, sz);
            if (map.getInt() != MAGIC || map.getInt() != VERSION) return null;
            int fpLen = map.getInt();
            if (fpLen < 0 || fpLen > 4096) return null;
            byte[] fpBuf = new byte[fpLen];
            map.get(fpBuf);
            String fp = new String(fpBuf, StandardCharsets.UTF_8);
            if (expectedFingerprint != null && !expectedFingerprint.equals(fp)) return null;
            int count = map.getInt();
            if (count < 0 || count > 500_000) return null;
            String[] keys = new String[count];
            long[] offsets = new long[count];
            int[] lengths = new int[count];
            long[] dates = new long[count];
            for (int i = 0; i < count; i++) {
                int kl = map.getInt();
                if (kl < 0 || kl > 8192) return null;
                byte[] kb = new byte[kl];
                map.get(kb);
                keys[i] = new String(kb, StandardCharsets.UTF_8);
                offsets[i] = map.getLong();
                lengths[i] = map.getInt();
                dates[i] = map.getLong();
            }
            return new Pack(fp, keys, offsets, lengths, dates, map);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Zero-copy InputStream over a MappedByteBuffer slice. */
    private static final class SliceInputStream extends InputStream {
        private final ByteBuffer buf;
        SliceInputStream(ByteBuffer buf) { this.buf = buf; }
        @Override public int read() { return buf.hasRemaining() ? (buf.get() & 0xFF) : -1; }
        @Override public int read(byte[] b, int off, int len) {
            int rem = buf.remaining();
            if (rem <= 0) return -1;
            int n = Math.min(len, rem);
            buf.get(b, off, n);
            return n;
        }
        @Override public int available() { return buf.remaining(); }
    }

    static volatile java.util.function.UnaryOperator<String> resolver = p ->
        zombie.ZomboidFileSystem.instance != null ? zombie.ZomboidFileSystem.instance.getString(p) : p;

    /** Hook at IndieFileLoader.getStreamReader(String) entry (42.23). Returns null to fall through to disk. */
    public static InputStreamReader tryOpenReader(String path) { return tryOpenReader(path, false); }

    /** Hook at IndieFileLoader.getStreamReader(String, boolean) entry. Returns null to fall through to disk. */
    public static InputStreamReader tryOpenReader(String path, boolean bIgnoreZip) {
        if (!guard.on || path == null) return null;
        try {
            String resolved = path;
            try {
                String r = resolver.apply(path);
                if (r != null) resolved = r;
            } catch (Throwable ignored) {}
            String norm = normalize(resolved);
            if (!eligible(norm)) return null;
            Pack p = activePack;
            Path src = Path.of(resolved);
            if (RECORDED.size() < 50_000) RECORDED.putIfAbsent(norm, src);   // hits too: the next pack replaces this one
            if (p != null) {
                ByteBuffer slice = p.slice(norm, src);
                if (slice == null) {
                    String rawNorm = normalize(path);
                    if (rawNorm != null && !rawNorm.equals(norm)) slice = p.slice(rawNorm, src);
                }
                if (slice != null) {
                    hits.increment();
                    return new InputStreamReader(new SliceInputStream(slice), StandardCharsets.UTF_8);
                }
            }
            if (packable(src)) misses.increment();
            return null;
        } catch (Throwable t) {
            guard.fail(t);
            return null;
        }
    }

    /** A mod that writes a file at every start must not have the whole pack written again for it: opening a few files is nothing against writing 72 MB. */
    static boolean worthPacking(long missed, int recorded) { return missed * 100 > recorded; }

    /** Called at menu/first frame: when over 1 % of the files read were missing from the pack or had changed, a new pack of all of them is built in the background. */
    static void scheduleBackgroundBuild() {
        if (!guard.on || RECORDED.isEmpty() || !worthPacking(misses.sum(), RECORDED.size()) || !BUILD_SCHEDULED.compareAndSet(false, true)) return;
        Threads.bootPool().execute(() -> {
            try {
                Path out = defaultPath();
                int n = build(out, currentFingerprint(), RECORDED);
                if (n > 0) Log.say("modMegapack: packed " + n + " files into " + out.getFileName() + " for next boot");
            } catch (Throwable ignored) {
            } finally {
                BUILD_SCHEDULED.set(false);
            }
        });
    }

    static void setPackForTest(Pack p) { activePack = p; }

    static int recorded() { return RECORDED.size(); }

    static void resetForTest() {
        activePack = null;
        RECORDED.clear();
        BUILD_SCHEDULED.set(false);
        hits.reset();
        misses.reset();
        packPath = null;
    }

    // ---- bytecode rewrite (body-only, addsFields = false) ----

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(INDIE_LOADER)) return pzbutter.Miss.because("ModMegapack.rewrite: !m.thisClass().asInternalName().equals(INDIE_LOADER)");
        String desc2 = "(Ljava/lang/String;Z)Ljava/io/InputStreamReader;";
        String desc1 = "(Ljava/lang/String;)Ljava/io/InputStreamReader;";
        boolean has2 = Rewrites.method(m, "getStreamReader", desc2) != null;
        boolean has1 = !has2 && Rewrites.method(m, "getStreamReader", desc1) != null;
        if (!has2 && !has1) return pzbutter.Miss.because("ModMegapack.rewrite: getStreamReader not found");
        String desc = has2 ? desc2 : desc1;
        ClassDesc mm = ClassDesc.of("pzbutter.ModMegapack");
        ClassDesc str = ClassDesc.of("java.lang.String");
        ClassDesc isr = ClassDesc.of("java.io.InputStreamReader");
        CodeTransform ct = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label miss = cb.newLabel();
                if (has2) {
                    cb.aload(0).iload(1)
                        .invokestatic(mm, "tryOpenReader", MethodTypeDesc.of(isr, str, java.lang.constant.ConstantDescs.CD_boolean));
                } else {
                    cb.aload(0)
                        .invokestatic(mm, "tryOpenReader", MethodTypeDesc.of(isr, str));
                }
                cb.dup().ifnull(miss).areturn().labelBinding(miss).pop();
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("getStreamReader") && x.methodType().equalsString(desc), ct));
    }
}
