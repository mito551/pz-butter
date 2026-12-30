package pzbutter;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.zip.CRC32C;
import java.util.zip.Inflater;

import zombie.core.textures.ImageData;
import zombie.core.textures.MipMapLevel;
import zombie.core.utils.BooleanGrid;
import zombie.core.utils.WrappedBuffer;

// TODO: Variant rounds (V-009)
/**
 * texCompressDiskCache (Plan 35 Task 7): compressed texture blocks kept on disk, keyed by the exact pixels they came from, so
 * a later launch skips making them again. One file per mip level. A file is used only when its header repeats the key (and the
 * driver) and its data checks out; anything else is a miss and the file goes. Lookups before the index is read are misses.
 * No method throws into the caller.
 */
public final class TexDiskCache {
    private TexDiskCache() {}

    public static final Guard guard = new Guard("texCompressDiskCache");
    /** texCompressSkipDecode (Plan 33 I7 Beat): later boots build a pack page's ImageData from the cached blocks without decoding it. */
    public static final Guard skipGuard = new Guard("texCompressSkipDecode");

    static final int KIND_BC3 = 1, KIND_DRIVER = 2;
    private static final int MAGIC = 0x505A4254 /* PZBT */, FORMAT = 1;
    private static final String SUFFIX = ".pzbt", MANIFEST = "manifest.bin";
    private static final java.util.HexFormat HEX = java.util.HexFormat.of();
    private static final VarHandle LONG_LE = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle INT_BE = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle LONG_BE = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);
    private static final ThreadLocal<CRC32C> TL_CRC = ThreadLocal.withInitial(CRC32C::new);
    private static final ThreadLocal<byte[]> TL_HDR = ThreadLocal.withInitial(() -> new byte[12]);

    static final AtomicLong bc3Hits = new AtomicLong(), bc3Misses = new AtomicLong(), badFiles = new AtomicLong();

    /** The size cap of all stores together. */
    static volatile long capBytes = 2048L << 20;

    /** Payloads waiting in memory (queued writes, preloads) stay under this. */
    static long memoryCap() {
        return Math.clamp(Runtime.getRuntime().maxMemory() / 96, 8L << 20, 64L << 20);
    }

    private static final List<Store> STORES = new CopyOnWriteArrayList<>();

    static volatile Store bc3 = new Store(() -> CacheDir.of("texc-bc3", "bc3-v" + Bc3.VERSION), KIND_BC3);

    static void init() {
        guard.arm();
        skipGuard.arm();
        if (!guard.on) skipGuard.on = false;   // inert without the cache it reads
        if (guard.on) capBytes = (long) Settings.num("texCompressDiskCacheMb") << 20;
    }

    /**
     * One pass over position..limit, which stay: little-endian longs, then the tail a byte at a time. Runs on the file worker
     * over every texture. The file names depend on it.
     */
    static long hash64(ByteBuffer b) {
        if (b.hasArray()) return hash64Bytes(b.array(), b.arrayOffset() + b.position(), b.remaining());
        ByteBuffer s = b.slice().order(ByteOrder.LITTLE_ENDIAN);
        int n = s.limit(), i = 0;
        long h = 0x5A17C0DEL;
        for (; i + 8 <= n; i += 8) {
            h = (h ^ s.getLong(i)) * 0x9E3779B97F4A7C15L;
            h ^= h >>> 29;
        }
        for (; i < n; i++) {
            h = (h ^ (s.get(i) & 0xff)) * 0x9E3779B97F4A7C15L;
            h ^= h >>> 29;
        }
        h ^= n;
        h *= 0xBF58476D1CE4E5B9L;
        return h ^ (h >>> 32);
    }

    private static long hash64Bytes(byte[] arr, int off, int n) {
        int i = 0;
        long h = 0x5A17C0DEL;
        for (; i + 8 <= n; i += 8) {
            h = (h ^ (long) LONG_LE.get(arr, off + i)) * 0x9E3779B97F4A7C15L;
            h ^= h >>> 29;
        }
        for (; i < n; i++) {
            h = (h ^ (arr[off + i] & 0xff)) * 0x9E3779B97F4A7C15L;
            h ^= h >>> 29;
        }
        h ^= n;
        h *= 0xBF58476D1CE4E5B9L;
        return h ^ (h >>> 32);
    }

    private static long hash64Utf8(String s) {
        int n = s.length();
        for (int i = 0; i < n; i++) {
            if (s.charAt(i) >= 0x80) {
                byte[] utf = s.getBytes(StandardCharsets.UTF_8);
                return hash64Bytes(utf, 0, utf.length);
            }
        }
        int i = 0;
        long h = 0x5A17C0DEL;
        for (; i + 8 <= n; i += 8) {
            long v = (s.charAt(i) & 0xffL)
                | ((s.charAt(i + 1) & 0xffL) << 8)
                | ((s.charAt(i + 2) & 0xffL) << 16)
                | ((s.charAt(i + 3) & 0xffL) << 24)
                | ((s.charAt(i + 4) & 0xffL) << 32)
                | ((s.charAt(i + 5) & 0xffL) << 40)
                | ((s.charAt(i + 6) & 0xffL) << 48)
                | ((s.charAt(i + 7) & 0xffL) << 56);
            h = (h ^ v) * 0x9E3779B97F4A7C15L;
            h ^= h >>> 29;
        }
        for (; i < n; i++) {
            h = (h ^ (s.charAt(i) & 0xffL)) * 0x9E3779B97F4A7C15L;
            h ^= h >>> 29;
        }
        h ^= n;
        h *= 0xBF58476D1CE4E5B9L;
        return h ^ (h >>> 32);
    }

    private static int crc(ByteBuffer b) {
        CRC32C c = TL_CRC.get();
        c.reset();
        if (b.hasArray()) c.update(b.array(), b.arrayOffset() + b.position(), b.remaining());
        else c.update(b.slice());
        return (int) c.getValue();
    }

    private static int crc(byte[] b, int off, int len) {
        CRC32C c = TL_CRC.get();
        c.reset();
        c.update(b, off, len);
        return (int) c.getValue();
    }

    /** Modified UTF-8 bytes as DataOutputStream.writeUTF writes them, cached for ASCII driver strings. */
    private static byte[] modUtf8(String s) {
        int n = s.length();
        boolean ascii = true;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c == 0 || c >= 0x80) { ascii = false; break; }
        }
        if (ascii) {
            byte[] out = new byte[n];
            for (int i = 0; i < n; i++) out[i] = (byte) s.charAt(i);
            return out;
        }
        try {
            var baos = new ByteArrayOutputStream(n + 8);
            new DataOutputStream(baos).writeUTF(s);
            byte[] full = baos.toByteArray();
            return java.util.Arrays.copyOfRange(full, 2, full.length);
        } catch (IOException e) { throw new AssertionError(e); }
    }

    private static boolean matchesUtf(byte[] file, int pos, byte[] expected) {
        int len = ((file[pos] & 0xff) << 8) | (file[pos + 1] & 0xff);
        if (len != expected.length || pos + 2 + len > file.length) return false;
        return java.util.Arrays.equals(file, pos + 2, pos + 2 + len, expected, 0, len);
    }

    /** The pixels of one level: the first w x h x 4 bytes of the buffer. */
    record Key(int crc32c, long hash64, int w, int h, int level) {
        static Key of(ByteBuffer rgba, int w, int h, int level) {
            int len = w * h * 4;
            if (rgba.hasArray()) {
                byte[] arr = rgba.array();
                int off = rgba.arrayOffset();
                return new Key(crc(arr, off, len), hash64Bytes(arr, off, len), w, h, level);
            }
            ByteBuffer px = rgba.duplicate();
            px.limit(len).position(0);
            return new Key(crc(px), TexDiskCache.hash64(px), w, h, level);
        }

        String fileName() {
            return HEX.toHexDigits(crc32c) + HEX.toHexDigits(hash64) + "-" + w + "x" + h + "-" + level + SUFFIX;
        }
    }

    record Hit(int format, ByteBuffer payload) {}

    private static final class Entry {
        final long size;
        volatile long used;
        Entry(long size, long used) { this.size = size; this.used = used; }
    }

    private static final AtomicLong lastStamp = new AtomicLong();

    /** Milliseconds, but never twice the same, so the least recently used is one file. */
    private static long stamp() {
        long now = System.currentTimeMillis();
        return lastStamp.updateAndGet(last -> Math.max(now, last + 1));
    }

    static final class Store {
        private final Supplier<Path> folder;
        private final int kind;
        /** GL vendor|renderer|version for the driver store, empty for BC3. */
        volatile String driver = "";
        private volatile String cachedDriverStr;
        private volatile byte[] cachedDriverUtf;
        private final ConcurrentHashMap<String, Entry> index = new ConcurrentHashMap<>();
        final AtomicLong sizeBytes = new AtomicLong();
        private volatile Path dir;
        private volatile boolean ready;
        private boolean started;

        byte[] driverUtf() {
            String d = driver;
            if (d == cachedDriverStr && cachedDriverUtf != null) return cachedDriverUtf;
            byte[] u = modUtf8(d);
            cachedDriverUtf = u;
            cachedDriverStr = d;
            return u;
        }

        private void putEntry(String name, Entry e) {
            Entry prev = index.put(name, e);
            sizeBytes.addAndGet(e.size - (prev != null ? prev.size : 0L));
        }

        private void removeEntry(String name) {
            Entry prev = index.remove(name);
            if (prev != null) sizeBytes.addAndGet(-prev.size);
        }

        Store(Supplier<Path> folder, int kind) {
            this.folder = folder;
            this.kind = kind;
        }

        boolean ready() {
            return ready;
        }

        private synchronized void start() {
            if (started) return;
            started = true;
            STORES.add(this);
            Thread t = Threads.daemon(this::readIndex, "PZButter-texcache-index");
            t.start();
        }

        /** One directory listing, plus the manifest's last-use times. */
        private void readIndex() {
            try {
                Path d = folder.get();
                if (d == null) return;
                java.util.HashMap<String, Long> used = null;
                try (var in = new DataInputStream(new ByteArrayInputStream(Files.readAllBytes(d.resolve(MANIFEST))))) {
                    int count = in.readInt();
                    used = java.util.HashMap.newHashMap(Math.max(0, count));
                    for (int i = count; i > 0; i--) used.put(in.readUTF(), in.readLong());
                } catch (IOException e) {
                    // none yet: the files' own times stand
                }
                try (DirectoryStream<Path> files = Files.newDirectoryStream(d, "*" + SUFFIX)) {
                    for (Path p : files) {
                        BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class);
                        String name = p.getFileName().toString();
                        Long u = used == null ? null : used.get(name);
                        long sz = a.size();
                        if (index.putIfAbsent(name, new Entry(sz, u != null ? u : a.lastModifiedTime().toMillis())) == null) {
                            sizeBytes.addAndGet(sz);
                        }
                    }
                }
                dir = d;
                ready = true;
            } catch (Throwable t) {
                guard.fail(t);
            }
        }

        ByteBuffer lookup(Key key) {
            Hit hit = read(key);
            return hit == null ? null : hit.payload();
        }

        boolean contains(Key key) {
            return ready && index.containsKey(key.fileName());
        }

        boolean containsName(String name) {
            return ready && index.containsKey(name);
        }

        /** The entry for key, its payload in a direct buffer; null for a miss. */
        Hit read(Key key) {
            if (!ready) {
                start();
                return null;
            }
            return readByName(key, key.fileName());
        }

        Hit readByName(Key key, String name) {
            if (!ready) {
                start();
                return null;
            }
            try {
                Entry e = index.get(name);
                if (e == null) return null;
                byte[] file;
                try {
                    file = Files.readAllBytes(dir.resolve(name));
                } catch (NoSuchFileException gone) {
                    removeEntry(name);
                    return null;
                }
                Hit hit = parse(file, key);
                if (hit == null) {
                    badFiles.incrementAndGet();
                    removeEntry(name);
                    Files.deleteIfExists(dir.resolve(name));
                    return null;
                }
                e.used = stamp();
                return hit;
            } catch (IOException e) {
                return null;
            } catch (Throwable t) {
                guard.fail(t);
                return null;
            }
        }

        private Hit parse(byte[] file, Key key) {
            byte[] drv = driverUtf();
            int hdr = 36 + 2 + drv.length + 12;
            if (file.length < hdr) return null;
            if ((int) INT_BE.get(file, 0) != MAGIC || (int) INT_BE.get(file, 4) != FORMAT || (int) INT_BE.get(file, 8) != kind) return null;
            if ((int) INT_BE.get(file, 12) != key.crc32c || (long) LONG_BE.get(file, 16) != key.hash64
                || (int) INT_BE.get(file, 24) != key.w || (int) INT_BE.get(file, 28) != key.h || (int) INT_BE.get(file, 32) != key.level) return null;
            if (!matchesUtf(file, 36, drv)) return null;
            int p = 38 + drv.length;
            int format = (int) INT_BE.get(file, p);
            int length = (int) INT_BE.get(file, p + 4);
            int check = (int) INT_BE.get(file, p + 8);
            int payloadOff = p + 12;
            if (length <= 0 || length != file.length - payloadOff) return null;
            if (crc(file, payloadOff, length) != check) return null;
            ByteBuffer direct = ByteBuffer.allocateDirect(length).order(ByteOrder.nativeOrder());
            direct.put(file, payloadOff, length).flip();
            return new Hit(format, direct);
        }

        /** Queues the payload (position..limit, which stay) for writing. A dropped or failed write is a later miss. */
        void put(Key key, int glFormat, ByteBuffer payload) {
            try {
                if (!ready) {
                    start();
                    return;
                }
                int pos = payload.position(), length = payload.remaining();
                byte[] drv = driverUtf();
                int hdr = 38 + drv.length + 12;
                byte[] file = new byte[hdr + length];
                INT_BE.set(file, 0, MAGIC);
                INT_BE.set(file, 4, FORMAT);
                INT_BE.set(file, 8, kind);
                INT_BE.set(file, 12, key.crc32c);
                LONG_BE.set(file, 16, key.hash64);
                INT_BE.set(file, 24, key.w);
                INT_BE.set(file, 28, key.h);
                INT_BE.set(file, 32, key.level);
                file[36] = (byte) (drv.length >>> 8);
                file[37] = (byte) drv.length;
                System.arraycopy(drv, 0, file, 38, drv.length);
                int p = 38 + drv.length;
                INT_BE.set(file, p, glFormat);
                INT_BE.set(file, p + 4, length);
                if (payload.hasArray()) System.arraycopy(payload.array(), payload.arrayOffset() + pos, file, hdr, length);
                else payload.get(pos, file, hdr, length);
                INT_BE.set(file, p + 8, crc(file, hdr, length));
                String name = key.fileName();
                CacheDir.queueWrite(dir.resolve(name), file, memoryCap(), () -> {
                    putEntry(name, new Entry(file.length, stamp()));
                    prune();
                });
            } catch (Throwable t) {
                guard.fail(t);
            }
        }

        /** A small side file next to the blocks (a source index entry); null when absent or the index is not read yet. */
        byte[] readSide(String name) {
            if (!ready) { start(); return null; }
            try { return Files.readAllBytes(dir.resolve(name)); }
            catch (IOException e) { return null; }
            catch (Throwable t) { guard.fail(t); return null; }
        }

        /** Queues a side file. ponytail: the prune does not count or drop side files (about 10 KB each); count them if packs that change often pile them up. */
        void putSide(String name, byte[] bytes) {
            try { if (ready) CacheDir.queueWrite(dir.resolve(name), bytes, memoryCap(), () -> { }); }
            catch (Throwable t) { guard.fail(t); }
        }

        private void saveManifest() {
            try {
                var out = new ByteArrayOutputStream();
                var data = new DataOutputStream(out);
                var all = new ArrayList<>(index.entrySet());
                data.writeInt(all.size());
                for (var e : all) {
                    data.writeUTF(e.getKey());
                    data.writeLong(e.getValue().used);
                }
                Files.write(dir.resolve(MANIFEST), out.toByteArray());
            } catch (IOException e) {
                // the files' own times stand next launch
            }
        }
    }

    /** On the writer thread: past the cap, the least recently used files go until 90 % of it is left. */
    private static void prune() {
        long total = totalBytes();
        if (total <= capBytes) return;
        record Old(Store store, String name, long size, long used) {}
        var all = new ArrayList<Old>();
        for (Store s : STORES) s.index.forEach((name, e) -> all.add(new Old(s, name, e.size, e.used)));
        all.sort(Comparator.comparingLong(Old::used));
        long keep = capBytes / 10 * 9;
        for (Old old : all) {
            if (total <= keep) break;
            try {
                Files.deleteIfExists(old.store.dir.resolve(old.name));
            } catch (IOException e) {
                continue;
            }
            old.store.removeEntry(old.name);
            total -= old.size;
        }
    }

    private static long totalBytes() {
        long total = 0;
        for (Store s : STORES) total += s.sizeBytes.get();
        return total;
    }

    // ---- part 2: the driver's own compressed bytes ----

    private static final int GL_COMPRESSED_RGBA = 34030, GL_DXT5 = 0x83F3, GL_RGBA = 6408, GL_UNSIGNED_BYTE = 5121;
    private static final int GL_TEXTURE_COMPRESSED = 0x86A1, GL_TEXTURE_INTERNAL_FORMAT = 0x1003, GL_TEXTURE_COMPRESSED_IMAGE_SIZE = 0x86A0;

    static final AtomicLong driverHits = new AtomicLong(), driverMisses = new AtomicLong(), readbacks = new AtomicLong(), keysMade = new AtomicLong();

    /**
     * What the file worker made for one ImageData: a key per level it had, and, when every level was cached, their payloads. mips:
     * the keys are of the built chain; else of the raw base.
     */
    record Preloaded(boolean mips, Key[] keys, ByteBuffer[] buffers, ByteBuffer[] payloads, int[] formats, long bytes) {}

    /** ImageData (by identity: it does not override equals) to its keys, until it is uploaded or disposed. */
    private static final Map<Object, Preloaded> prepared = Collections.synchronizedMap(new WeakHashMap<>());
    private static final AtomicLong preloadedSum = new AtomicLong();

    private static void putPrepared(Object image, Preloaded p) {
        Preloaded old = prepared.put(image, p);
        long delta = p.bytes - (old != null ? old.bytes : 0L);
        if (delta != 0) preloadedSum.addAndGet(delta);
    }

    private static void removePrepared(Object image) {
        Preloaded old = prepared.remove(image);
        if (old != null && old.bytes != 0) preloadedSum.addAndGet(-old.bytes);
    }

    /** Made at the first upload, when the driver can be named; until then every preload misses. */
    static volatile Store driverStore;

    /** The upload under way; render thread only. */
    private static Object uploading;
    private static Preloaded current;
    private static boolean replay, replayed, stubNow /* the image is a placeholder without pixels */;
    private static boolean firstReplayChecked, mixedLogged, stubLost;
    private static ByteBuffer readBuffer;

    /** File worker, after a load task decoded imageData: mips when its chain is built. */
    @Guarded(value = "guard", check = true)
    public static void prepare(Object imageData, boolean mips) {
        if (!FastTransform.active("texCompress")) return;
        if (!(imageData instanceof ImageData image) || image.data == null) return;
        if (stubs.containsKey(image)) return;
        if (!zombie.core.textures.TextureID.useCompressionOption) return;
        if (TexCompress.encoded.containsKey(image)) return;   // texCompress's blocks serve it
        int count = mips ? image.getMipMapCount() : 1;
        if (count <= 0) return;
        Key[] keys = new Key[count];
        ByteBuffer[] buffers = new ByteBuffer[count];
        for (int i = 0; i < count; i++) {
            MipMapLevel level = mips ? image.getMipMapData(i) : image.data;
            buffers[i] = level.getBuffer();
            keys[i] = Key.of(buffers[i], level.width, level.height, i);
            keysMade.incrementAndGet();
        }
        putPrepared(image, preload(mips, keys, buffers));
    }

    /** Every level's payload, or none: when one is missing, or the memory cap has no room for all. */
    private static Preloaded preload(boolean mips, Key[] keys, ByteBuffer[] buffers) {
        Preloaded none = new Preloaded(mips, keys, buffers, null, null, 0);
        Store store = driverStore;
        if (store == null || !store.ready()) return none;
        String[] names = new String[keys.length];
        for (int i = 0; i < keys.length; i++) {
            String name = keys[i].fileName();
            if (!store.containsName(name)) return none;
            names[i] = name;
        }
        ByteBuffer[] payloads = new ByteBuffer[keys.length];
        int[] formats = new int[keys.length];
        long bytes = 0, cap = memoryCap(), room = cap - preloadedSum.get();
        boolean reconciled = false;
        for (int i = 0; i < keys.length; i++) {
            Hit hit = store.readByName(keys[i], names[i]);
            if (hit == null || i > 0 && hit.format() != formats[0]) return none;   // saved in two formats: no complete texture
            bytes += hit.payload().remaining();
            if (bytes > room) {
                if (!reconciled) {
                    reconciled = true;
                    room = cap - preloadedBytes();
                }
                if (bytes > room) return none;
            }
            payloads[i] = hit.payload();
            formats[i] = hit.format();
        }
        return new Preloaded(mips, keys, buffers, payloads, formats, bytes);
    }

    private static long preloadedBytes() {
        synchronized (prepared) {
            long total = 0;
            for (Preloaded p : prepared.values()) total += p.bytes;
            preloadedSum.set(total);
            return total;
        }
    }

    /** OnEnter of TextureID.generateHwId(Z), render thread. */
    public static void onGenerateEnter(Object textureId, boolean arg) {
        uploading = null;
        current = null;
        stubNow = false;
        try {
            stubNow = !stubs.isEmpty() && textureId instanceof zombie.core.textures.TextureID t && stubs.containsKey(Fields.DATA.get(t));
            if (!guard.on && !stubNow) return;   // a placeholder's blocks are in memory, and it has nothing else
            if (!FastTransform.active("texCompress")) return;
            if (driverStore == null) openDriverStore(TexCompress.gl);
            if (prepared.isEmpty() || !(textureId instanceof zombie.core.textures.TextureID texture)) return;
            Object data = Fields.DATA.get(texture);
            if (!(data instanceof ImageData image) || !prepared.containsKey(image)) return;
            var params = texture.assetParams;
            int flags = params != null ? (int) Fields.FLAGS.get(params) : (zombie.core.textures.TextureID.useCompressionOption ? 4 : 0);
            boolean mipPath = arg && TexCompress.packMips(flags);
            beginUpload(image, mipPath, mipPath ? image.getMipMapCount() : 1);
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    private static final class Fields {
        static final VarHandle DATA = Game.field(zombie.core.textures.TextureID.class, "data", ImageData.class);
        static final VarHandle FLAGS = Game.field(zombie.core.textures.TextureID.TextureIDAssetParams.class, "flags", int.class);
    }

    /** The driver's folder: its blocks are its own, and another driver's are not used. */
    private static synchronized void openDriverStore(TexCompress.Gl gl) {
        if (driverStore != null) return;
        String driver = gl.getString(0x1F00) + "|" + gl.getString(0x1F01) + "|" + gl.getString(0x1F02);
        String folder = Long.toHexString(hash64(ByteBuffer.wrap(driver.getBytes(StandardCharsets.UTF_8))));
        Store store = new Store(() -> CacheDir.of("texc-drv", folder), KIND_DRIVER);
        store.driver = driver;
        store.start();
        driverStore = store;
    }

    /**
     * mipPath and levels: what the upload will send. The keys stand for those pixels only when the worker keyed the same path:
     * the mip path premultiplies the base in place, in the buffer a raw key was made from. Cached payloads need every level.
     */
    static void beginUpload(Object imageData, boolean mipPath, int levels) {
        Preloaded p = prepared.get(imageData);
        stubNow = stubs.containsKey(imageData);
        uploading = p == null ? null : imageData;
        current = p != null && p.mips == mipPath && (!mipPath || p.keys.length == levels) ? p : null;
        replay = current != null && current.payloads != null && current.keys.length == levels;
        replayed = false;
    }

    /** OnExit of generateHwId, also on a throw. */
    public static void endUpload() {
        Object image = uploading;
        if (image != null) removePrepared(image);
        uploading = null;
        current = null;
        stubNow = false;
    }

    public static void onDispose(Object imageData) {
        if (imageData == null) return;
        if (imageData == uploading) recordSrc(imageData, current);   // generateHwId disposes its image after the last level, before it returns
        removePrepared(imageData);
        srcKeys.remove(imageData);
    }

    /** Stands where generateHwId's upload would be stock's: the cached payload, or stock's call and a readback of the result. */
    static void upload(TexCompress.Gl gl, int target, int level, int internalFormat, int w, int h, int border, int format, int type, ByteBuffer pixels) {
        Preloaded p = guard.on || stubNow ? current : null;
        boolean known = p != null && internalFormat == GL_COMPRESSED_RGBA && format == GL_RGBA && type == GL_UNSIGNED_BYTE
            && level >= 0 && level < p.keys.length && p.keys[level].w == w && p.keys[level].h == h && p.buffers[level] == pixels;
        if (known && replay && replayUpload(gl, p, target, level, w, h, border)) return;
        if (!replayed) replay = false;   // a level went up the stock way before any cached one: so do the rest
        if (!known && replayed && !mixedLogged) {
            mixedLogged = true;
            Log.say("texCompressDiskCache: level " + level + " fell back after a cached level (mixed formats in one texture)");
        }
        if (stubNow && pixels != null) {   // four bytes stand for the whole level: the driver would read past them
            if (!stubLost) Log.say("texCompressSkipDecode: a picture's cached blocks could not be used after its decode was skipped; it stays empty until the next start");
            stubLost = true;
            pixels = null;
        }
        // C-576: left to pick, AMD's Windows driver takes DXT3. Next to our DXT5 levels the texture is incomplete, and GL draws it black
        boolean dxt5 = internalFormat == GL_COMPRESSED_RGBA && TexCompress.s3tc && !TexCompress.bc7On;
        gl.texImage2D(target, level, dxt5 ? GL_DXT5 : internalFormat, w, h, border, format, type, pixels);
        if (known && !replay) readBack(gl, p.keys[level], target, level);
    }

    @Guarded(value = "guard", orElse = "false")
    private static boolean replayUpload(TexCompress.Gl gl, Preloaded p, int target, int level, int w, int h, int border) {
        // a level saved as DXT3 while texCompress was off; a stub has no pixels, but all its levels come from here in one format
        if (TexCompress.s3tc && !stubNow && p.formats[level] != GL_DXT5) return false;
        boolean check = !firstReplayChecked;
        if (check) for (int i = 0; i < 8 && gl.getError() != 0; i++) { }
        gl.compressedTexImage2D(target, level, p.formats[level], w, h, border, p.payloads[level]);
        if (check) {
            firstReplayChecked = true;
            int error = gl.getError();
            if (error != 0) {
                guard.on = false;
                Log.say("texCompressDiskCache off: a cached upload gave GL error 0x" + Integer.toHexString(error));
                return false;
            }
        }
        replayed = true;
        driverHits.incrementAndGet();
        return true;
    }

    @Guarded("guard")
    private static void readBack(TexCompress.Gl gl, Key key, int target, int level) {
        driverMisses.incrementAndGet();
        Store store = driverStore;
        if (store == null || !store.ready() || store.contains(key) || gl.getTexLevelParameteri(target, level, GL_TEXTURE_COMPRESSED) == 0) return;
        int format = gl.getTexLevelParameteri(target, level, GL_TEXTURE_INTERNAL_FORMAT);
        int size = gl.getTexLevelParameteri(target, level, GL_TEXTURE_COMPRESSED_IMAGE_SIZE);
        // no readback and no allocation when the writer's queue has no room
        if (size <= 0 || !CacheDir.canQueue(size, memoryCap())) return;
        if (readBuffer == null || readBuffer.capacity() < size) readBuffer = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
        readBuffer.clear().limit(size);
        if (!gl.getCompressedTexImage(target, level, readBuffer)) return;
        readBuffer.position(0).limit(size);
        store.put(key, format, readBuffer);
        readbacks.incrementAndGet();
    }

    // ---- texCompressSkipDecode: a pack page's blocks found by its source bytes, no decode ----

    static final AtomicLong decodeSkipped = new AtomicLong(), srcWritten = new AtomicLong();
    private static final int MAGIC_SRC = 0x505A4253 /* PZBS */, FORMAT_SRC = 2 /* 2: with the click mask */;
    private static final String SRC_SUFFIX = ".pzbs";

    /** C-298: true when the disk cache holds state keyed on this image (its buffers must stay). */
    static boolean tracked(Object image) { return prepared.containsKey(image) || stubs.containsKey(image); }

    /** The images made without a decode: their pixel buffers are placeholders, so nothing but the cached upload may read them. */
    private static final Map<Object, Boolean> stubs = Collections.synchronizedMap(new WeakHashMap<>());
    /** A pack task to the key of the page it read, until its decode finished; then the image to the key, until its upload. */
    static final Map<Object, Long> srcByTask = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Object, Src> srcKeys = Collections.synchronizedMap(new WeakHashMap<>());

    /** A decoded page's key and its packed click mask (null: the page has none). */
    private record Src(long key, byte[] mask) {}

    /** Test seam: what onGenerateEnter does after it found the image prepared. */
    static void onGenerateEnterForTest(Object image, boolean mipPath, int levels) { beginUpload(image, mipPath, levels); }

    /** Test seam: the first cached upload has been checked, so stubs may be made. */
    static void setReplayCheckedForTest(boolean v) { firstReplayChecked = v; }

    static boolean isStub(Object imageData) { return imageData != null && stubs.containsKey(imageData); }

    /** What the cache knows of one source page: how the upload goes, the key of every level, and the packed click mask (null: none). */
    record SrcMeta(boolean mips, int width, int height, boolean solid, Key[] keys, byte[] mask) {}

    private static final class MaskScratch {
        private static final int MAX_RETAIN = 2 << 20;
        final Inflater inflater = new Inflater();
        final byte[] eof = new byte[1];
        byte[] raw = new byte[0];
        byte[] out = new byte[0];

        byte[] raw(int n) {
            if (n > MAX_RETAIN) return new byte[n];
            if (raw.length < n) raw = new byte[n];
            return raw;
        }

        byte[] out(int n) {
            if (n > MAX_RETAIN) return new byte[n];
            if (out.length < n) out = new byte[n];
            return out;
        }
    }

    private static final ThreadLocal<MaskScratch> TL_MASK = ThreadLocal.withInitial(MaskScratch::new);

    private static final class GridField {
        static final VarHandle VALUE = Game.field(BooleanGrid.class, "value", int[].class);
    }

    private static final byte MASK_RLE_MAGIC = 0x52;   // 'R' (never collides with zlib CMF whose low nibble is 8)

    /** The page's click mask (one bit a pixel, set where the picture is not see-through), packed. File worker: 0.5 MB for a 2048x2048 page. */
    static byte[] packMask(BooleanGrid mask, int w, int h) {
        int rawInts = Math.multiplyExact((w + 31) / 32, h);
        VarHandle gv = GridField.VALUE;
        int[] vals;
        if (gv != null) {
            vals = (int[]) gv.get(mask);
        } else {
            ByteBuffer bb = ByteBuffer.allocate(rawInts * 4);
            mask.PutToByteBuffer(bb);
            bb.flip();
            vals = new int[rawInts];
            for (int i = 0; i < rawInts; i++) vals[i] = bb.getInt();
        }
        // Int-word RLE: [0x52][token...]. Token: 0x00..0x7F => (t+1) literal ints; 0x80..0xFF => (t-126) repeats of next int.
        MaskScratch sc = TL_MASK.get();
        int maxBytes = 1 + rawInts * 4 + (rawInts / 128 + 2) * 2;
        byte[] out = sc.out(maxBytes);
        int p = 0;
        out[p++] = MASK_RLE_MAGIC;
        int i = 0;
        while (i < rawInts) {
            int v = vals[i];
            int run = 1;
            while (i + run < rawInts && run < 129 && vals[i + run] == v) run++;
            if (run >= 2) {
                out[p++] = (byte) (126 + run);   // 2..129 -> 128..255
                INT_BE.set(out, p, v);
                p += 4;
                i += run;
            } else {
                int litStart = i;
                i++;
                while (i < rawInts && i - litStart < 128) {
                    if (i + 1 < rawInts && vals[i] == vals[i + 1]) break;
                    i++;
                }
                int count = i - litStart;
                out[p++] = (byte) (count - 1);   // 1..128 -> 0..127
                for (int k = litStart; k < i; k++) {
                    INT_BE.set(out, p, vals[k]);
                    p += 4;
                }
            }
        }
        return java.util.Arrays.copyOf(out, p);
    }

    /** packMask's opposite; null when the bytes are not a mask of that size. Supports both RLE ('R') and legacy zlib masks. */
    static BooleanGrid unpackMask(byte[] packed, int w, int h) {
        if (packed == null || packed.length == 0) return null;
        int rawInts = Math.multiplyExact((w + 31) / 32, h);
        if (packed[0] == MASK_RLE_MAGIC) {
            BooleanGrid mask = new BooleanGrid(w, h);
            VarHandle gv = GridField.VALUE;
            int[] vals = gv != null ? (int[]) gv.get(mask) : new int[rawInts];
            int p = 1, end = packed.length, di = 0;
            while (p < end) {
                int tok = packed[p++] & 0xff;
                if (tok < 128) {
                    int count = tok + 1;
                    int bytes = count << 2;
                    if (di + count > rawInts || p + bytes > end) return null;
                    for (int k = 0; k < count; k++) {
                        vals[di++] = (int) INT_BE.get(packed, p);
                        p += 4;
                    }
                } else {
                    int count = tok - 126;
                    if (di + count > rawInts || p + 4 > end) return null;
                    int v = (int) INT_BE.get(packed, p);
                    p += 4;
                    java.util.Arrays.fill(vals, di, di + count, v);
                    di += count;
                }
            }
            if (di != rawInts) return null;
            if (gv == null) {
                ByteBuffer bb = ByteBuffer.allocate(rawInts * 4);
                for (int i = 0; i < rawInts; i++) bb.putInt(vals[i]);
                bb.flip();
                mask.LoadFromByteBuffer(bb);
            }
            return mask;
        }
        // Legacy zlib fallback (existing FORMAT_SRC=2 caches on disk)
        int rawLen = rawInts * 4;
        MaskScratch sc = TL_MASK.get();
        byte[] raw = sc.raw(rawLen);
        Inflater f = sc.inflater;
        f.reset();
        try {
            f.setInput(packed);
            if (f.inflate(raw, 0, rawLen) != rawLen || f.inflate(sc.eof) != 0 || !f.finished()) return null;
            BooleanGrid mask = new BooleanGrid(w, h);
            VarHandle gv = GridField.VALUE;
            if (gv != null) {
                int[] vals = (int[]) gv.get(mask);
                for (int i = 0; i < rawInts; i++) vals[i] = (int) INT_BE.get(raw, i << 2);
            } else {
                mask.LoadFromByteBuffer(ByteBuffer.wrap(raw, 0, rawLen));
            }
            return mask;
        } catch (java.util.zip.DataFormatException e) { return null; }
    }

    private static boolean readExact(java.io.InputStream in, byte[] buf, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) return false;
            off += n;
        }
        return true;
    }

    private static boolean skipExact(java.io.InputStream in, long n) throws IOException {
        while (n > 0) {
            long s = in.skip(n);
            if (s > 0) { n -= s; continue; }
            if (in.read() < 0) return false;
            n--;
        }
        return true;
    }

    /**
     * The page's name and the length, type and checksum of every PNG chunk: a changed or renamed page is another key. The game's decoder refuses a chunk
     * whose checksum is wrong, so the data itself is skipped. Stops at the picture's end, because the stream runs on to the end of the pack (284 MB for
     * Tiles2x). 0: not a whole PNG.
     */
    static long srcKey(java.io.InputStream page, String name) throws IOException {
        byte[] buf = TL_HDR.get();
        if (!readExact(page, buf, 8) || (long) LONG_BE.get(buf, 0) != 0x89504E470D0A1A0AL) return 0;
        long h = hash64Utf8(name);
        if (!readExact(page, buf, 8)) return 0;
        long head = (long) LONG_BE.get(buf, 0);
        for (;;) {
            if (head < 0) return 0;
            long len = head >>> 32;
            if (len > 0 && !skipExact(page, len)) return 0;
            if ((int) head == 0x49454E44 /* IEND */) {
                if (!readExact(page, buf, 4)) return 0;
                return mix(mix(h, head), (int) INT_BE.get(buf, 0));
            }
            if (!readExact(page, buf, 12)) return 0;   // this chunk's CRC + next chunk's length & type in one syscall
            h = mix(mix(h, head), (int) INT_BE.get(buf, 0));
            head = (long) LONG_BE.get(buf, 4);
        }
    }

    private static long mix(long h, long v) {
        h = (h ^ v) * 0x9E3779B97F4A7C15L;
        return h ^ (h >>> 29);
    }

    static String srcFileName(long srcKey) { return HEX.toHexDigits(srcKey) + SRC_SUFFIX; }

    static byte[] srcBytes(Store store, SrcMeta m) {
        byte[] drv = store.driverUtf();
        int maskLen = m.mask == null ? 0 : m.mask.length;
        int total = 8 + 2 + drv.length + 1 + 4 + 4 + 1 + 4 + m.keys.length * 24 + 4 + maskLen + 4;
        byte[] out = new byte[total];
        INT_BE.set(out, 0, MAGIC_SRC);
        INT_BE.set(out, 4, FORMAT_SRC);
        out[8] = (byte) (drv.length >>> 8);
        out[9] = (byte) drv.length;
        System.arraycopy(drv, 0, out, 10, drv.length);
        int p = 10 + drv.length;
        out[p++] = (byte) (m.mips ? 1 : 0);
        INT_BE.set(out, p, m.width); p += 4;
        INT_BE.set(out, p, m.height); p += 4;
        out[p++] = (byte) (m.solid ? 1 : 0);
        INT_BE.set(out, p, m.keys.length); p += 4;
        for (Key k : m.keys) {
            INT_BE.set(out, p, k.crc32c); p += 4;
            LONG_BE.set(out, p, k.hash64); p += 8;
            INT_BE.set(out, p, k.w); p += 4;
            INT_BE.set(out, p, k.h); p += 4;
            INT_BE.set(out, p, k.level); p += 4;
        }
        if (m.mask == null) {
            INT_BE.set(out, p, -1); p += 4;
        } else {
            INT_BE.set(out, p, maskLen); p += 4;
            System.arraycopy(m.mask, 0, out, p, maskLen); p += maskLen;
        }
        INT_BE.set(out, p, crc(out, 0, p));
        return out;
    }

    /** The meta of file bytes; null when the file is short, of another format or driver, or does not check out. */
    static SrcMeta parseSrc(byte[] file, String driver) {
        if (file == null || file.length < 10) return null;
        if ((int) INT_BE.get(file, 0) != MAGIC_SRC || (int) INT_BE.get(file, 4) != FORMAT_SRC) return null;
        byte[] drv = modUtf8(driver);
        if (!matchesUtf(file, 8, drv)) return null;
        int p = 10 + drv.length;
        if (p + 14 > file.length) return null;
        boolean mips = file[p++] != 0;
        int w = (int) INT_BE.get(file, p); p += 4;
        int h = (int) INT_BE.get(file, p); p += 4;
        boolean solid = file[p++] != 0;
        int n = (int) INT_BE.get(file, p); p += 4;
        if (n <= 0 || n > 20 || w <= 0 || h <= 0) return null;
        if (p + n * 24 + 8 > file.length) return null;
        Key[] keys = new Key[n];
        for (int i = 0; i < n; i++) {
            keys[i] = new Key((int) INT_BE.get(file, p), (long) LONG_BE.get(file, p + 4),
                (int) INT_BE.get(file, p + 12), (int) INT_BE.get(file, p + 16), (int) INT_BE.get(file, p + 20));
            p += 24;
        }
        int packed = (int) INT_BE.get(file, p); p += 4;
        int rem = file.length - p - 4;
        if (packed < -1 || (packed != -1 && packed != rem) || (packed == -1 && rem != 0)) return null;
        int check = (int) INT_BE.get(file, file.length - 4);
        if (crc(file, 0, file.length - 4) != check) return null;
        byte[] mask = packed == -1 ? null : java.util.Arrays.copyOfRange(file, p, p + packed);
        return new SrcMeta(mips, w, h, solid, keys, mask);
    }

    static SrcMeta readSrc(Store store, long srcKey) {
        return parseSrc(store.readSide(srcFileName(srcKey)), store.driver);
    }

    /** After the last level of an upload that was not a stub: the page's meta, so a later boot can skip its decode. */
    private static void recordSrc(Object image, Preloaded p) {
        Src src = srcKeys.remove(image);
        if (src == null || p == null || !skipGuard.on || stubs.containsKey(image) || !(image instanceof ImageData img)) return;
        Store store = driverStore;
        if (store == null || !store.ready()) return;
        byte[] bytes = srcBytes(store, new SrcMeta(p.mips, img.getWidth(), img.getHeight(), img.isSolid(), p.keys, src.mask));
        if (bytes == null) return;
        store.putSide(srcFileName(src.key), bytes);
        srcWritten.incrementAndGet();
    }

    private static final class Img {
        static final VarHandle MIPS = Game.field(ImageData.class, "mipMaps", MipMapLevel[].class);
        static final VarHandle PREMUL = Game.field(ImageData.class, "preMultipliedAlphaDone", boolean.class);
        static final VarHandle SOLID = Game.field(ImageData.class, "solid", boolean.class);
        static final VarHandle FS = Game.field(zombie.fileSystem.FileTask.class, "fileSystem", zombie.fileSystem.FileSystem.class);
        static final VarHandle MASK = Game.field(zombie.asset.FileTask_LoadPackImage.class, "mask", boolean.class);
    }

    /**
     * An ImageData for the page with placeholder pixel buffers (4 bytes each) and the dimensions, level count and flags the real one
     * would have, registered with the payloads of every level; null (and nothing left behind) when any piece does not fit. Its only
     * reader may be the cached upload (beginUpload checks the path and level count, so a mismatch is refused here instead).
     */
    static ImageData makeStub(SrcMeta m, int flags, String name) {
        Store store = driverStore;
        if (store == null || !store.ready() || !firstReplayChecked || (flags & 384) != 0) return null;
        boolean mipPath = TexCompress.packMips(flags);
        if (m.mips != mipPath || PzvoYield.yields(m.keys[0].w, m.keys[0].h, flags, name)) return null;
        BooleanGrid mask = m.mask == null ? null : unpackMask(m.mask, m.width, m.height);
        if (m.mask != null && mask == null) return null;
        ImageData img = new ImageData(m.width, m.height, new WrappedBuffer(4));
        try {
            MipMapLevel base = img.data;
            int expect = mipPath ? ImageData.calculateNumMips(base.width, base.height) : 1;
            if (m.keys.length != expect || m.keys[0].w != base.width || m.keys[0].h != base.height) { img.dispose(); return null; }
            ByteBuffer[] buffers = new ByteBuffer[expect];
            buffers[0] = base.getBuffer();
            if (expect > 1) {
                MipMapLevel[] rest = new MipMapLevel[expect - 1];
                for (int i = 1; i < expect; i++) {
                    rest[i - 1] = new MipMapLevel(m.keys[i].w, m.keys[i].h, new WrappedBuffer(4));
                    buffers[i] = rest[i - 1].getBuffer();
                }
                Img.MIPS.set(img, rest);
            }
            Img.PREMUL.set(img, true);
            Img.SOLID.set(img, m.solid);
            img.alphaPaddingDone = true;
            img.mask = mask;
            Preloaded p = preload(m.mips, m.keys, buffers);
            if (p.payloads == null) { img.dispose(); return null; }
            stubs.put(img, Boolean.TRUE);
            putPrepared(img, p);
            return img;
        } catch (Throwable t) {
            try { img.dispose(); } catch (Throwable ignored) { }
            skipGuard.fail(t);
            return null;
        }
    }

    /**
     * OnEnter of FileTask_LoadPackImage.call (file worker): the stub for a page whose blocks are cached, else null and stock decodes
     * (the page's key is kept for the upload's record).
     */
    public static Object onPackEnter(Object task) {
        if (!skipGuard.on || !guard.on) return null;
        try {
            if (!FastTransform.active("texCompress") || !zombie.core.textures.TextureID.useCompressionOption) return null;
            Store store = driverStore;
            if (store == null || !store.ready() || !firstReplayChecked) return null;
            int flags = TexCompress.reflectFlags(task);
            if ((flags & 4) == 0 || (flags & 384) != 0) return null;
            String pack = TexCompress.text(task, "packName"), page = TexCompress.text(task, "imageName");
            var fs = (zombie.fileSystem.FileSystem) Img.FS.get(task);
            if (pack == null || page == null || fs == null) return null;
            long key;
            try (var in = fs.openStream(fs.getTexturePackDevice(pack), page)) { key = srcKey(in, pack + "/" + page); }
            catch (IOException e) { return null; }   // the decode meets the same and reports it
            if (key == 0) return null;
            SrcMeta m = readSrc(store, key);
            ImageData stub = m == null || (m.mask != null) != (boolean) Img.MASK.get(task) ? null : makeStub(m, flags, pack + "/" + page);
            if (stub == null) { srcByTask.put(task, key); return null; }
            zombie.core.textures.TextureIDAssetManager.instance.waitFileTask();   // what call() does first
            if (decodeSkipped.incrementAndGet() == 1) Log.say("texCompressSkipDecode: the first texture page was taken from the cache without a decode");
            return stub;
        } catch (Throwable t) {
            skipGuard.fail(t);
            return null;
        }
    }

    /** OnExit of that call, after a decode: the image takes over its page's key; its mask is packed here, the texture takes it before the upload. */
    public static void onPackDecodedKey(Object task, Object ret) {
        Long key = srcByTask.remove(task);
        if (key == null || !(ret instanceof ImageData img) || stubs.containsKey(ret)) return;
        srcKeys.put(ret, new Src(key, img.mask == null ? null : packMask(img.mask, img.getWidth(), img.getHeight())));
    }

    static String stats() {
        return "texCompressDiskCache: bc3 hits " + bc3Hits.get() + " misses " + bc3Misses.get() + ", driver hits " + driverHits.get()
            + " misses " + driverMisses.get() + " readbacks " + readbacks.get() + ", decode skipped " + decodeSkipped.get() + " pages kept " + srcWritten.get() + ", " + badFiles.get() + " bad files, store "
            + Fmt.f1(totalBytes() / 1048576.0) + " MB";
    }

    /** At world exit: the manifests, and the applied line once the cache was asked. */
    static void report() {
        if (bc3Hits.get() + bc3Misses.get() + driverHits.get() + driverMisses.get() == 0) return;
        for (Store s : STORES) if (s.ready) CacheDir.queueTask(s::saveManifest);
        Log.say(stats());
    }

    /** Test seam: the stores of earlier tests no longer count towards the cap. */
    static void forgetStores() {
        STORES.clear();
    }
}
