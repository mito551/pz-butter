package pzbutter;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.lang.invoke.VarHandle;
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
import java.util.zip.Deflater;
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

    private static int crc(ByteBuffer b) {
        CRC32C c = new CRC32C();
        c.update(b.slice());
        return (int) c.getValue();
    }

    /** The pixels of one level: the first w x h x 4 bytes of the buffer. */
    record Key(int crc32c, long hash64, int w, int h, int level) {
        static Key of(ByteBuffer rgba, int w, int h, int level) {
            ByteBuffer px = rgba.duplicate();
            px.limit(w * h * 4).position(0);
            return new Key(crc(px), TexDiskCache.hash64(px), w, h, level);
        }

        String fileName() {
            var hex = java.util.HexFormat.of();   // String.format was a third of this cache's own render-thread time while filling
            return hex.toHexDigits(crc32c) + hex.toHexDigits(hash64) + "-" + w + "x" + h + "-" + level + SUFFIX;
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
        private final ConcurrentHashMap<String, Entry> index = new ConcurrentHashMap<>();
        private volatile Path dir;
        private volatile boolean ready;
        private boolean started;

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
                var used = new java.util.HashMap<String, Long>();
                try (var in = new DataInputStream(new ByteArrayInputStream(Files.readAllBytes(d.resolve(MANIFEST))))) {
                    for (int i = in.readInt(); i > 0; i--) used.put(in.readUTF(), in.readLong());
                } catch (IOException e) {
                    // none yet: the files' own times stand
                }
                try (DirectoryStream<Path> files = Files.newDirectoryStream(d, "*" + SUFFIX)) {
                    for (Path p : files) {
                        BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class);
                        String name = p.getFileName().toString();
                        Long u = used.get(name);
                        index.putIfAbsent(name, new Entry(a.size(), u != null ? u : a.lastModifiedTime().toMillis()));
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

        /** The entry for key, its payload in a direct buffer; null for a miss. */
        Hit read(Key key) {
            if (!ready) {
                start();
                return null;
            }
            try {
                String name = key.fileName();
                Entry e = index.get(name);
                if (e == null) return null;
                byte[] file;
                try {
                    file = Files.readAllBytes(dir.resolve(name));
                } catch (NoSuchFileException gone) {
                    index.remove(name);
                    return null;
                }
                Hit hit = parse(file, key);
                if (hit == null) {
                    badFiles.incrementAndGet();
                    index.remove(name);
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
            try {
                var bytes = new ByteArrayInputStream(file);
                var in = new DataInputStream(bytes);
                if (in.readInt() != MAGIC || in.readInt() != FORMAT || in.readInt() != kind) return null;
                if (!new Key(in.readInt(), in.readLong(), in.readInt(), in.readInt(), in.readInt()).equals(key)) return null;
                if (!in.readUTF().equals(driver)) return null;
                int format = in.readInt(), length = in.readInt(), check = in.readInt();
                if (length <= 0 || length != bytes.available()) return null;
                ByteBuffer payload = ByteBuffer.wrap(file, file.length - length, length);
                if (crc(payload) != check) return null;
                ByteBuffer direct = ByteBuffer.allocateDirect(length).order(ByteOrder.nativeOrder());
                direct.put(payload).flip();
                return new Hit(format, direct);
            } catch (IOException e) {
                return null;
            }
        }

        /** Queues the payload (position..limit, which stay) for writing. A dropped or failed write is a later miss. */
        void put(Key key, int glFormat, ByteBuffer payload) {
            try {
                if (!ready) {
                    start();
                    return;
                }
                ByteBuffer data = payload.slice();
                int length = data.remaining();
                var out = new ByteArrayOutputStream(length + 128);
                var head = new DataOutputStream(out);
                head.writeInt(MAGIC);
                head.writeInt(FORMAT);
                head.writeInt(kind);
                head.writeInt(key.crc32c);
                head.writeLong(key.hash64);
                head.writeInt(key.w);
                head.writeInt(key.h);
                head.writeInt(key.level);
                head.writeUTF(driver);
                head.writeInt(glFormat);
                head.writeInt(length);
                head.writeInt(crc(data));
                byte[] bytes = new byte[length];
                data.get(bytes);
                out.writeBytes(bytes);
                byte[] file = out.toByteArray();
                String name = key.fileName();
                CacheDir.queueWrite(dir.resolve(name), file, memoryCap(), () -> {
                    index.put(name, new Entry(file.length, stamp()));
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
            old.store.index.remove(old.name);
            total -= old.size;
        }
    }

    private static long totalBytes() {
        long total = 0;
        for (Store s : STORES) for (Entry e : s.index.values()) total += e.size;
        return total;
    }

    // ---- part 2: the driver's own compressed bytes ----

    private static final int GL_COMPRESSED_RGBA = 34030, GL_RGBA = 6408, GL_UNSIGNED_BYTE = 5121;
    private static final int GL_TEXTURE_COMPRESSED = 0x86A1, GL_TEXTURE_INTERNAL_FORMAT = 0x1003, GL_TEXTURE_COMPRESSED_IMAGE_SIZE = 0x86A0;

    static final AtomicLong driverHits = new AtomicLong(), driverMisses = new AtomicLong(), readbacks = new AtomicLong(), keysMade = new AtomicLong();

    /**
     * What the file worker made for one ImageData: a key per level it had, and, when every level was cached, their payloads. mips:
     * the keys are of the built chain; else of the raw base.
     */
    record Preloaded(boolean mips, Key[] keys, ByteBuffer[] buffers, ByteBuffer[] payloads, int[] formats, long bytes) {}

    /** ImageData (by identity: it does not override equals) to its keys, until it is uploaded or disposed. */
    private static final Map<Object, Preloaded> prepared = Collections.synchronizedMap(new WeakHashMap<>());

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
        prepared.put(image, preload(mips, keys, buffers));
    }

    /** Every level's payload, or none: when one is missing, or the memory cap has no room for all. */
    private static Preloaded preload(boolean mips, Key[] keys, ByteBuffer[] buffers) {
        Preloaded none = new Preloaded(mips, keys, buffers, null, null, 0);
        Store store = driverStore;
        if (store == null) return none;
        for (Key key : keys) if (!store.contains(key)) return none;
        ByteBuffer[] payloads = new ByteBuffer[keys.length];
        int[] formats = new int[keys.length];
        long bytes = 0, room = memoryCap() - preloadedBytes();
        for (int i = 0; i < keys.length; i++) {
            Hit hit = store.read(keys[i]);
            if (hit == null || (bytes += hit.payload().remaining()) > room) return none;
            payloads[i] = hit.payload();
            formats[i] = hit.format();
        }
        return new Preloaded(mips, keys, buffers, payloads, formats, bytes);
    }

    private static long preloadedBytes() {
        synchronized (prepared) {
            long total = 0;
            for (Preloaded p : prepared.values()) total += p.bytes;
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
        if (image != null) prepared.remove(image);
        uploading = null;
        current = null;
        stubNow = false;
    }

    public static void onDispose(Object imageData) {
        if (imageData == null) return;
        if (imageData == uploading) recordSrc(imageData, current);   // generateHwId disposes its image after the last level, before it returns
        prepared.remove(imageData);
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
        gl.texImage2D(target, level, internalFormat, w, h, border, format, type, pixels);
        if (known && !replay) readBack(gl, p.keys[level], target, level);
    }

    @Guarded(value = "guard", orElse = "false")
    private static boolean replayUpload(TexCompress.Gl gl, Preloaded p, int target, int level, int w, int h, int border) {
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

    /** The page's click mask (one bit a pixel, set where the picture is not see-through), packed. File worker: 0.5 MB for a 2048x2048 page. */
    static byte[] packMask(BooleanGrid mask, int w, int h) {
        ByteBuffer raw = ByteBuffer.allocate(maskBytes(w, h));
        mask.PutToByteBuffer(raw);
        Deflater d = new Deflater(Deflater.BEST_SPEED);
        try {
            d.setInput(raw.array());
            d.finish();
            byte[] out = new byte[raw.capacity() + raw.capacity() / 1000 + 64];   // more than the worst case of incompressible bytes
            return java.util.Arrays.copyOf(out, d.deflate(out));
        } finally { d.end(); }
    }

    /** packMask's opposite; null when the bytes are not a mask of that size. */
    static BooleanGrid unpackMask(byte[] packed, int w, int h) {
        Inflater f = new Inflater();
        try {
            byte[] raw = new byte[maskBytes(w, h)];
            f.setInput(packed);
            if (f.inflate(raw) != raw.length || f.inflate(new byte[1]) != 0 || !f.finished()) return null;
            BooleanGrid mask = new BooleanGrid(w, h);
            mask.LoadFromByteBuffer(ByteBuffer.wrap(raw));
            return mask;
        } catch (java.util.zip.DataFormatException e) { return null; }
        finally { f.end(); }
    }

    /** BooleanGrid's own size: whole ints a row. */
    private static int maskBytes(int w, int h) { return Math.multiplyExact((w + 31) / 32 * 4, h); }

    /**
     * The page's name and the length, type and checksum of every PNG chunk: a changed or renamed page is another key. The game's decoder refuses a chunk
     * whose checksum is wrong, so the data itself is skipped. Stops at the picture's end, because the stream runs on to the end of the pack (284 MB for
     * Tiles2x). 0: not a whole PNG.
     */
    static long srcKey(java.io.InputStream page, String name) throws IOException {
        var in = new DataInputStream(page);
        try {
            if (in.readLong() != 0x89504E470D0A1A0AL) return 0;
            long h = hash64(ByteBuffer.wrap(name.getBytes(StandardCharsets.UTF_8)));
            for (;;) {
                long head = in.readLong();   // length, type
                if (head < 0) return 0;
                in.skipNBytes(head >>> 32);
                h = mix(mix(h, head), in.readInt());
                if ((int) head == 0x49454E44 /* IEND */) return h;
            }
        } catch (java.io.EOFException e) { return 0; }
    }

    private static long mix(long h, long v) {
        h = (h ^ v) * 0x9E3779B97F4A7C15L;
        return h ^ (h >>> 29);
    }

    static String srcFileName(long srcKey) { return String.format("%016x" + SRC_SUFFIX, srcKey); }

    static byte[] srcBytes(Store store, SrcMeta m) {
        try {
            var out = new ByteArrayOutputStream();
            var d = new DataOutputStream(out);
            d.writeInt(MAGIC_SRC);
            d.writeInt(FORMAT_SRC);
            d.writeUTF(store.driver);
            d.writeBoolean(m.mips);
            d.writeInt(m.width);
            d.writeInt(m.height);
            d.writeBoolean(m.solid);
            d.writeInt(m.keys.length);
            for (Key k : m.keys) { d.writeInt(k.crc32c); d.writeLong(k.hash64); d.writeInt(k.w); d.writeInt(k.h); d.writeInt(k.level); }
            d.writeInt(m.mask == null ? -1 : m.mask.length);
            if (m.mask != null) d.write(m.mask);
            d.writeInt(crc(ByteBuffer.wrap(out.toByteArray())));   // over everything above
            return out.toByteArray();
        } catch (IOException e) { return null; }
    }

    /** The meta of file bytes; null when the file is short, of another format or driver, or does not check out. */
    static SrcMeta parseSrc(byte[] file, String driver) {
        try {
            if (file == null || file.length < 8) return null;
            var in = new DataInputStream(new ByteArrayInputStream(file));
            if (in.readInt() != MAGIC_SRC || in.readInt() != FORMAT_SRC || !in.readUTF().equals(driver)) return null;
            boolean mips = in.readBoolean();
            int w = in.readInt(), h = in.readInt();
            boolean solid = in.readBoolean();
            int n = in.readInt();
            if (n <= 0 || n > 20 || w <= 0 || h <= 0) return null;
            Key[] keys = new Key[n];
            for (int i = 0; i < n; i++) keys[i] = new Key(in.readInt(), in.readLong(), in.readInt(), in.readInt(), in.readInt());
            int packed = in.readInt();
            if (packed < -1 || packed != -1 && packed != in.available() - 4) return null;
            byte[] mask = packed == -1 ? null : in.readNBytes(packed);
            int check = in.readInt();
            if (in.available() != 0 || crc(ByteBuffer.wrap(file, 0, file.length - 4)) != check) return null;
            return new SrcMeta(mips, w, h, solid, keys, mask);
        } catch (IOException e) { return null; }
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
            prepared.put(img, p);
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
