package pzbutter;

import java.io.File;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * bootCanonCache (C-290): the canonical paths of the game's mod folders (ZomboidFileSystem$PZFolder.set), kept between boots.
 * Under Wine one getCanonicalFile costs ~3 ms (a server round trip per path part), ~10 s per boot on a large list. An entry is
 * the strings the game computed, replayed while every folder above the canonical path has the modification time it had when
 * the entry was recorded (a rename or case change inside a folder changes that folder's time). Anything else: the game's code.
 */
public final class CanonCache {
    private CanonCache() {}

    public static final Guard guard = new Guard("bootCanonCache");
    /** Tests switch this off: the cache only acts under Wine, where it pays. */
    static volatile boolean wineOnly = true;

    public record Hit(String canon, String canonUri, String lowerUri) {}

    /** Entry with lazily-parsed File and URI objects so repeated hits in one boot avoid re-running new URI(...). */
    static final class Entry {
        final Hit hit;
        final long stamp;
        File canonFile;
        URI canonUriObj;
        URI lowerUriObj;

        Entry(Hit hit, long stamp) {
            this.hit = hit;
            this.stamp = stamp;
        }

        Entry(Hit hit, long stamp, File canonFile, URI canonUriObj, URI lowerUriObj) {
            this.hit = hit;
            this.stamp = stamp;
            this.canonFile = canonFile;
            this.canonUriObj = canonUriObj;
            this.lowerUriObj = lowerUriObj;
        }

        File canonFile() {
            File f = canonFile;
            if (f == null) canonFile = f = new File(hit.canon());
            return f;
        }

        URI canonUriObj() throws java.net.URISyntaxException {
            URI u = canonUriObj;
            if (u == null) canonUriObj = u = new URI(hit.canonUri());
            return u;
        }

        URI lowerUriObj() throws java.net.URISyntaxException {
            URI u = lowerUriObj;
            if (u == null) {
                u = hit.lowerUri().equals(hit.canonUri()) ? canonUriObj() : new URI(hit.lowerUri());
                lowerUriObj = u;
            }
            return u;
        }
    }

    private static final String HEADER = "canon\t1";
    private static final Map<String, Entry> saved = new ConcurrentHashMap<>(512), used = new ConcurrentHashMap<>(512);
    private static final Map<String, Long> times = new ConcurrentHashMap<>(256);
    // ponytail: plain counters for checkpoint() log only (removes lock xadd per hit)
    private static long hits, misses;
    private static volatile boolean loaded, dirty;

    static boolean on() { return guard.on && (!wineOnly || Wine.detected()); }

    static Path file() { return Dirs.out("cache/canon.tsv").toPath(); }

    static void reset() {
        saved.clear(); used.clear(); times.clear();
        hits = misses = 0L;
        loaded = dirty = false;
    }

    /** Double-checked lock: zero monitor overhead on the hot path once loaded. */
    static void ensureLoaded() {
        if (!loaded) loadIfNeeded();
    }

    private static synchronized void loadIfNeeded() {
        if (!loaded) load(file());
    }

    /** Single-read bulk parser directly into saved (zero BufferedReader, zero regex split, zero intermediate HashMap copy). */
    static synchronized void load(Path f) {
        loaded = true;
        saved.clear();
        try {
            if (!Files.isRegularFile(f)) return;
            String all = Files.readString(f, StandardCharsets.UTF_8);
            int n = all.length();
            int nl = all.indexOf('\n');
            int hdrEnd = nl < 0 ? n : (nl > 0 && all.charAt(nl - 1) == '\r' ? nl - 1 : nl);
            if (hdrEnd != HEADER.length() || !all.regionMatches(0, HEADER, 0, hdrEnd)) return;
            int pos = nl < 0 ? n : nl + 1;
            while (pos < n) {
                int lineEnd = all.indexOf('\n', pos);
                int nextPos = lineEnd < 0 ? n : lineEnd + 1;
                int le = lineEnd < 0 ? n : (lineEnd > pos && all.charAt(lineEnd - 1) == '\r' ? lineEnd - 1 : lineEnd);
                if (le - pos < 10 || all.charAt(pos) != 'P' || all.charAt(pos + 1) != '\t') { saved.clear(); return; }
                int t2 = all.indexOf('\t', pos + 2);
                if (t2 < 0 || t2 >= le) { saved.clear(); return; }
                int t3 = all.indexOf('\t', t2 + 1);
                if (t3 < 0 || t3 >= le) { saved.clear(); return; }
                int t4 = all.indexOf('\t', t3 + 1);
                if (t4 < 0 || t4 >= le) { saved.clear(); return; }
                int t5 = all.indexOf('\t', t4 + 1);
                if (t5 < 0 || t5 >= le) { saved.clear(); return; }
                int extra = all.indexOf('\t', t5 + 1);
                if (extra >= 0 && extra < le) { saved.clear(); return; }
                String k = all.substring(pos + 2, t2);
                String canon = all.substring(t2 + 1, t3);
                String canonUri = all.substring(t3 + 1, t4);
                String lowerUri = all.substring(t4 + 1, t5);
                long st = Long.parseLong(all, t5 + 1, le, 10);
                saved.put(k, new Entry(new Hit(canon, canonUri, lowerUri), st));
                pos = nextPos;
            }
        } catch (Throwable t) { saved.clear(); }
    }

    /** The folder's modification time, read once per boot. */
    private static long time(String dir) {
        Long cached = times.get(dir);
        if (cached != null) return cached;
        long m = new File(dir).lastModified();
        times.putIfAbsent(dir, m);
        return m;
    }

    /** Parent path without allocating a File object (matches File.getParent() for canonical paths). */
    private static String parentPath(String p) {
        int sep = p.lastIndexOf(File.separatorChar);
        if (File.separatorChar != '/' && sep < 0) sep = p.lastIndexOf('/');
        if (sep <= 0) return sep == 0 && p.length() > 1 ? p.substring(0, 1) : null;
        return p.substring(0, sep);
    }

    static long stamp(String canon) {
        long tSelf = time(canon);
        String p = parentPath(canon);
        long tParent = p == null ? 0L : time(p);
        return (tSelf * 1_000_003L + tParent) * 31L + 2L;
    }

    /** Fast internal lookup returning the cached Entry (including lazily parsed File/URI objects). */
    static Entry hitEntry(String abs) {
        Entry e = used.get(abs);   // already validated or recorded earlier this boot: skip re-stamping and used.put
        if (e != null) {
            hits++;
            return e;
        }
        e = saved.get(abs);
        if (e == null || stamp(e.hit.canon()) != e.stamp) {
            misses++;
            return null;
        }
        used.put(abs, e);
        hits++;
        return e;
    }

    /** The recorded answer for this absolute path while its folders are unchanged, else null. */
    public static Hit hit(String abs) {
        Entry e = hitEntry(abs);
        return e == null ? null : e.hit;
    }

    public static void record(String abs, String canon, String canonUri, String lowerUri) {
        if (abs.indexOf('\t') >= 0 || abs.indexOf('\n') >= 0 || canon.indexOf('\n') >= 0) return;
        used.put(abs, new Entry(new Hit(canon, canonUri, lowerUri), stamp(canon)));
        dirty = true;
    }

    /** Records with already-constructed File/URI objects from PZFolder.set() so later hits skip new URI(...) parsing. */
    static void recordResolved(String abs, File canon, URI canonUri, URI lowerUri) {
        String cPath = canon.getPath();
        if (abs.indexOf('\t') >= 0 || abs.indexOf('\n') >= 0 || cPath.indexOf('\n') >= 0) return;
        used.put(abs, new Entry(new Hit(cPath, canonUri.toString(), lowerUri.toString()), stamp(cPath), canon, canonUri, lowerUri));
        dirty = true;
    }

    /** Fast unsynchronized UTF-8 byte buffer for save() — zero BufferedWriter lock per write, zero Long.toString() allocs. */
    private static final class FastBuf {
        final java.io.OutputStream out;
        final byte[] buf = new byte[65536];
        int pos;

        FastBuf(java.io.OutputStream out) { this.out = out; }

        void flush() throws java.io.IOException {
            if (pos > 0) { out.write(buf, 0, pos); pos = 0; }
        }

        void ensure(int need) throws java.io.IOException {
            if (pos + need > buf.length) flush();
        }

        void put(byte b) throws java.io.IOException {
            if (pos == buf.length) flush();
            buf[pos++] = b;
        }

        void putUtf8(String s) throws java.io.IOException {
            int n = s.length();
            if (pos + n * 3 > buf.length) flush();
            byte[] b = buf;
            int p = pos;
            for (int i = 0; i < n; i++) {
                char c = s.charAt(i);
                if (c < 0x80) {
                    b[p++] = (byte) c;
                } else {
                    pos = p;
                    byte[] rem = s.substring(i).getBytes(StandardCharsets.UTF_8);
                    if (pos + rem.length > b.length) flush();
                    if (rem.length > b.length) out.write(rem);
                    else { System.arraycopy(rem, 0, b, pos, rem.length); pos += rem.length; }
                    return;
                }
            }
            pos = p;
        }

        void putLong(long v) throws java.io.IOException {
            if (pos + 24 > buf.length) flush();
            byte[] b = buf;
            int p = pos;
            if (v == 0L) { b[p++] = '0'; pos = p; return; }
            if (v < 0L) {
                if (v == Long.MIN_VALUE) { putUtf8("-9223372036854775808"); return; }
                b[p++] = '-';
                v = -v;
            }
            int start = p;
            while (v > 0L) {
                long q = v / 10L;
                b[p++] = (byte) ('0' + (int) (v - q * 10L));
                v = q;
            }
            for (int l = start, r = p - 1; l < r; l++, r--) {
                byte t = b[l]; b[l] = b[r]; b[r] = t;
            }
            pos = p;
        }
    }

    /** Writes the entries asked for or recorded this boot (the rest are dropped). False when nothing changed or the write failed. */
    @SuppressWarnings("unchecked")
    static synchronized boolean save(Path f) {
        if (!dirty && used.size() == saved.size()) return false;
        try {
            Map.Entry<String, Entry>[] arr = used.entrySet().toArray(new Map.Entry[0]);
            Arrays.sort(arr, (a, b) -> a.getKey().compareTo(b.getKey()));
            Files.createDirectories(f.getParent());
            Path part = f.resolveSibling(f.getFileName() + ".part");
            try (var out = Files.newOutputStream(part)) {
                FastBuf fb = new FastBuf(out);
                fb.putUtf8(HEADER);
                fb.put((byte) '\n');
                for (Map.Entry<String, Entry> me : arr) {
                    Entry e = me.getValue();
                    Hit h = e.hit;
                    fb.ensure(4);
                    fb.buf[fb.pos++] = 'P';
                    fb.buf[fb.pos++] = '\t';
                    fb.putUtf8(me.getKey());
                    fb.put((byte) '\t');
                    fb.putUtf8(h.canon());
                    fb.put((byte) '\t');
                    fb.putUtf8(h.canonUri());
                    fb.put((byte) '\t');
                    fb.putUtf8(h.lowerUri());
                    fb.put((byte) '\t');
                    fb.putLong(e.stamp);
                    fb.put((byte) '\n');
                }
                fb.flush();
            }
            Files.move(part, f, StandardCopyOption.REPLACE_EXISTING);
            saved.clear();
            saved.putAll(used);
            dirty = false;
            return true;
        } catch (Throwable t) { return false; }
    }

    /** Main menu and world entry: save when something changed, and say what the cache did. */
    public static void checkpoint(String why) {
        if (!on() || !loaded) return;
        long h = hits, m = misses;
        boolean wrote = save(file());
        Log.say("bootCanonCache: " + h + " hits, " + m + " misses, " + used.size() + " kept" + (wrote ? ", saved" : "") + " (" + why + ")");
    }
}
