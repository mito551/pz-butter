package pzbutter;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * modClassReadAhead (C-269, Plan 11 Task 3): the Java mods' classes are loaded (not initialised) on background threads at the first frame,
 * so the game thread finds them already defined when play needs them. A class is read with {@code Class.forName(name, false, loader)}: no static
 * initialiser runs early. Budgets: 15 s, 700 MiB free heap (checked every 100 classes), 8,000 classes; a machine with 2 or fewer cores does not
 * start it. Skipped: META-INF/, package-info, module-info and ZombieBuddy's own classes. Never throws.
 */
public final class ClassReadAhead {
    private ClassReadAhead() {}

    private static final LongSupplier STOCK_CLOCK = System::nanoTime;
    private static final int SIG_CEN = 0x02014b50;
    private static final int SIG_END = 0x06054b50;
    private static final byte[] META_INF = "META-INF/".getBytes(StandardCharsets.ISO_8859_1);
    private static final byte[] ZB_PFX = "me/zed_0xff/zombie_buddy/".getBytes(StandardCharsets.ISO_8859_1);
    private static final byte[] VULKAN = "org/lwjgl/vulkan/".getBytes(StandardCharsets.ISO_8859_1);   // Viewpoint's jar brings 3,840 of them; the game draws with OpenGL
    private static final byte[] PKG_INFO = "package-info.class".getBytes(StandardCharsets.ISO_8859_1);
    private static final byte[] MOD_INFO = "module-info.class".getBytes(StandardCharsets.ISO_8859_1);

    /** The stop conditions; the two suppliers are the test seam (nanoTime, free heap bytes). */
    record Budget(long maxNs, long minFreeBytes, int maxClasses, LongSupplier clock, LongSupplier freeBytes) {
        static Budget stock() {
            Runtime rt = Runtime.getRuntime();
            return new Budget(15_000_000_000L, 700L << 20, 8000, STOCK_CLOCK,
                () -> rt.maxMemory() - (rt.totalMemory() - rt.freeMemory()));
        }
    }

    private static int u16(byte[] a, int i) { return (a[i] & 0xFF) | ((a[i + 1] & 0xFF) << 8); }
    private static int i32(byte[] a, int i) { return (a[i] & 0xFF) | ((a[i + 1] & 0xFF) << 8) | ((a[i + 2] & 0xFF) << 16) | ((a[i + 3] & 0xFF) << 24); }

    private static boolean startsWith(byte[] a, int off, int len, byte[] pat) {
        if (len < pat.length) return false;
        for (int i = 0; i < pat.length; i++) if (a[off + i] != pat[i]) return false;
        return true;
    }

    private static boolean endsWith(byte[] a, int off, int len, byte[] pat) {
        if (len < pat.length) return false;
        int base = off + len - pat.length;
        for (int i = 0; i < pat.length; i++) if (a[base + i] != pat[i]) return false;
        return true;
    }

    /** Fast ZIP Central Directory scan: reads only the CD bytes, avoids ZipEntry and skipped-String allocations, converts '/'->'.' in-place. */
    private static boolean readNamesFromCd(Path jar, ArrayList<String> out) throws IOException {
        try (FileChannel ch = FileChannel.open(jar, StandardOpenOption.READ)) {
            long sz = ch.size();
            if (sz < 22) return false;
            int tailLen = (int) Math.min(sz, 65557L);
            byte[] tail = new byte[tailLen];
            readFully(ch, tail, sz - tailLen);
            int eocd = -1;
            for (int i = tailLen - 22; i >= 0; i--) {
                if (i32(tail, i) == SIG_END && i + 22 + u16(tail, i + 20) == tailLen) { eocd = i; break; }
            }
            if (eocd < 0) return false;
            int count = u16(tail, eocd + 10);
            int cdSize = i32(tail, eocd + 12);
            long cdOff = i32(tail, eocd + 16) & 0xFFFFFFFFL;
            if (count == 0xFFFF || cdSize < 0 || cdOff == 0xFFFFFFFFL || cdOff + cdSize > sz || cdSize > 32 * 1024 * 1024) return false;

            byte[] cd;
            int cdPos;
            if (cdOff >= sz - tailLen) {
                cd = tail;
                cdPos = (int) (cdOff - (sz - tailLen));
            } else {
                cd = new byte[cdSize];
                readFully(ch, cd, cdOff);
                cdPos = 0;
            }
            int cdEnd = cdPos + cdSize;
            out.ensureCapacity(out.size() + count);
            for (int i = 0; i < count; i++) {
                if (cdPos + 46 > cdEnd || i32(cd, cdPos) != SIG_CEN) return false;
                int nLen = u16(cd, cdPos + 28);
                int eLen = u16(cd, cdPos + 30);
                int cLen = u16(cd, cdPos + 32);
                int recLen = 46 + nLen + eLen + cLen;
                if (cdPos + recLen > cdEnd) return false;
                int nOff = cdPos + 46;
                // Must end with ".class" (6 bytes) and not be a directory
                if (nLen > 6 && cd[nOff + nLen - 1] == 's' && cd[nOff + nLen - 2] == 's'
                        && cd[nOff + nLen - 3] == 'a' && cd[nOff + nLen - 4] == 'l'
                        && cd[nOff + nLen - 5] == 'c' && cd[nOff + nLen - 6] == '.') {
                    byte c0 = cd[nOff];
                    if (!(c0 == 'M' && startsWith(cd, nOff, nLen, META_INF))
                            && !(c0 == 'm' && startsWith(cd, nOff, nLen, ZB_PFX))
                            && !(c0 == 'o' && startsWith(cd, nOff, nLen, VULKAN))) {
                        boolean skipInfo = false;
                        if (nLen >= 17 && cd[nOff + nLen - 7] == 'o') {
                            if (nLen >= 18 && endsWith(cd, nOff, nLen, PKG_INFO) && (nLen == 18 || cd[nOff + nLen - 19] == '/')) skipInfo = true;
                            else if (endsWith(cd, nOff, nLen, MOD_INFO) && (nLen == 17 || cd[nOff + nLen - 18] == '/')) skipInfo = true;
                        }
                        if (!skipInfo) {
                            int clsLen = nLen - 6;
                            for (int k = nOff, end = nOff + clsLen; k < end; k++) {
                                if (cd[k] == '/') cd[k] = '.';
                            }
                            out.add(new String(cd, nOff, clsLen, StandardCharsets.ISO_8859_1));
                        }
                    }
                }
                cdPos += recLen;
            }
            return true;
        }
    }

    private static void readFully(FileChannel ch, byte[] dst, long pos) throws IOException {
        ByteBuffer bb = ByteBuffer.wrap(dst);
        long p = pos;
        while (bb.hasRemaining()) {
            int r = ch.read(bb, p);
            if (r < 0) throw new IOException("EOF");
            p += r;
        }
    }

    /** The class names of the jars in order, without the entries the read-ahead skips. */
    static List<String> names(List<Path> jars) {
        ArrayList<String> out = new ArrayList<>(256);
        for (Path jar : jars) {
            try {
                if (readNamesFromCd(jar, out)) continue;
                try (ZipFile z = new ZipFile(jar.toFile())) {
                    namesFromZip(z, out);
                }
            } catch (IOException | RuntimeException ex) { /* an unreadable jar adds nothing */ }
        }
        return out;
    }

    /** The slow way, for a jar whose directory {@link #readNamesFromCd} does not take. */
    static void namesFromZip(ZipFile z, List<String> out) {
        for (var e = z.entries(); e.hasMoreElements(); ) {
            ZipEntry ze = e.nextElement();
            String n = ze.getName();
            if (ze.isDirectory() || !n.endsWith(".class") || n.startsWith("META-INF/") || n.startsWith("me/zed_0xff/zombie_buddy/") || n.startsWith("org/lwjgl/vulkan/")) continue;
            String base = n.substring(n.lastIndexOf('/') + 1);
            if (base.equals("package-info.class") || base.equals("module-info.class")) continue;
            out.add(n.substring(0, n.length() - 6).replace('/', '.'));
        }
    }

    /** Reads the classes in order until a budget ends it; the result line names how many and why it stopped. */
    static String run(List<String> names, ClassLoader cl, Budget b) {
        LongSupplier clock = b.clock();
        boolean batchClock = clock == STOCK_CLOCK;
        long t0 = clock.getAsLong();
        long maxNs = b.maxNs();
        long minFree = b.minFreeBytes();
        int maxClasses = b.maxClasses();
        LongSupplier freeBytes = b.freeBytes();
        int done = 0, failed = 0, total = 0;
        String why = "all read";
        for (int i = 0, nSz = names.size(); i < nSz; i++) {
            if (total >= maxClasses) { why = "class budget"; break; }
            if (!batchClock || (total & 31) == 0) {
                if (clock.getAsLong() - t0 > maxNs) { why = "time budget"; break; }
            }
            if (total % 100 == 0 && freeBytes.getAsLong() < minFree) { why = "free heap below the floor"; break; }
            try { Class.forName(names.get(i), false, cl); done++; }
            catch (Throwable t) { failed++; }   // a class whose parent is missing: the game would not load it either
            total++;
        }
        return "modClassReadAhead: " + done + " classes read, " + failed + " not loadable, " + (clock.getAsLong() - t0) / 1_000_000 + " ms, " + why;
    }

    /** Multi-threaded read-ahead for production startup on 4+ core CPUs (AppClassLoader is parallel-capable). */
    static String runParallel(List<String> names, ClassLoader cl, Budget b, int threads) {
        if (threads <= 1 || names.size() < 64) return run(names, cl, b);
        long t0 = b.clock().getAsLong();
        int limit = Math.min(names.size(), b.maxClasses());
        AtomicInteger next = new AtomicInteger();
        AtomicInteger done = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        AtomicBoolean stop = new AtomicBoolean();
        AtomicReference<String> why = new AtomicReference<>(names.size() > b.maxClasses() ? "class budget" : "all read");
        CountDownLatch latch = new CountDownLatch(threads);
        for (int w = 0; w < threads; w++) {
            Thread worker = Threads.daemon(() -> {
                try {
                    int localDone = 0, localFailed = 0;
                    while (!stop.get()) {
                        int start = next.getAndAdd(16);
                        if (start >= limit) break;
                        int end = Math.min(start + 16, limit);
                        if (b.clock().getAsLong() - t0 > b.maxNs()) {
                            why.set("time budget");
                            stop.set(true);
                            break;
                        }
                        if ((start / 16) % 6 == 0 && b.freeBytes().getAsLong() < b.minFreeBytes()) {
                            why.set("free heap below the floor");
                            stop.set(true);
                            break;
                        }
                        for (int i = start; i < end && !stop.get(); i++) {
                            try { Class.forName(names.get(i), false, cl); localDone++; }
                            catch (Throwable t) { localFailed++; }
                        }
                    }
                    done.addAndGet(localDone);
                    failed.addAndGet(localFailed);
                } finally {
                    latch.countDown();
                }
            }, "PZButter classReadAhead-" + w);
            worker.setPriority(4);
            worker.start();
        }
        try { latch.await(); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
        return "modClassReadAhead: " + done.get() + " classes read, " + failed.get() + " not loadable, "
            + (b.clock().getAsLong() - t0) / 1_000_000 + " ms, " + why.get();
    }

    /** First frame (main thread): starts the background read when the key is on and the machine has more than 2 cores. Never throws. */
    static void start() {
        try {
            int cpus = Runtime.getRuntime().availableProcessors();
            if (!Settings.flag("modClassReadAhead") || cpus <= 2) return;
            List<Path> jars = new ArrayList<>();
            for (ModJars.State s : ModJars.zbStates()) if (Boolean.TRUE.equals(s.decision()) && s.jar() != null) jars.add(s.jar());
            if (jars.isEmpty()) return;
            int workers = Math.max(1, Math.min(4, cpus / 2));
            Thread t = Threads.daemon(() -> {
                try { Log.say(runParallel(names(jars), ClassLoader.getSystemClassLoader(), Budget.stock(), workers)); }
                catch (Throwable ex) { Log.say("modClassReadAhead: stopped: " + ex); }
            }, "PZButter classReadAhead");
            t.setPriority(4);
            t.start();
        } catch (Throwable t) { Log.say("modClassReadAhead: not started: " + t); }
    }
}
