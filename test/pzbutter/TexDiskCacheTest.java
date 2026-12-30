package pzbutter;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import pzbutter.TexDiskCache.Key;
import pzbutter.TexDiskCache.Store;

/** texCompressDiskCache (Plan 35 Task 7a): the store and texCompress's BC3 blocks. */
final class TexDiskCacheTest {
    private static final int BC3_FORMAT = 0x83F3;

    static void run() throws Exception {
        TexDiskCache.guard.arm();
        boolean was = TexDiskCache.guard.on;
        long cap = TexDiskCache.capBytes;
        TexDiskCache.guard.on = true;
        try {
            hashStable();
            keyDiffers();
            roundTrip();
            cacheStaleKeyMisses();
            cacheCorruptMisses();
            notReadyMisses();
            pruneLru();
            queueCapDrops();
            cacheWriteFailureIsMiss();
            encoderVersionPinned();
            encodeHitSameBytes();
            driver();
        } finally {
            TexDiskCache.guard.on = was;
            TexDiskCache.capBytes = cap;
        }
    }

    private static ByteBuffer random(int n, long seed) {
        byte[] b = new byte[n];
        new java.util.Random(seed).nextBytes(b);
        return ByteBuffer.wrap(b);
    }

    private static Store store(Path dir) throws Exception {
        Store s = new Store(() -> dir, TexDiskCache.KIND_BC3);
        s.lookup(new Key(0, 0, 1, 1, 0));   // the first use starts the index
        for (int i = 0; i < 500 && !s.ready(); i++) Thread.sleep(10);
        assert s.ready();
        return s;
    }

    private static Path tmp() throws Exception {
        return Files.createTempDirectory("pzbtex");
    }

    private static void flush() throws Exception {
        CacheDir.flushWrites();
    }

    private static Path only(Path dir) throws Exception {
        try (var s = Files.list(dir)) {
            var files = s.filter(p -> p.toString().endsWith(".pzbt")).toList();
            assert files.size() == 1 : files;
            return files.get(0);
        }
    }

    static void hashStable() {
        ByteBuffer b = random(1027, 7);
        long h = TexDiskCache.hash64(b);
        assert h == 0x2438928afa2e4376L : "hash64 changed: 0x" + Long.toHexString(h);
        assert b.position() == 0 && b.limit() == 1027;
    }

    static void keyDiffers() {
        ByteBuffer a = random(64, 1);
        Key k = Key.of(a, 4, 4, 0);
        assert k.equals(Key.of(random(64, 1), 4, 4, 0));
        ByteBuffer b = random(64, 1);
        b.put(63, (byte) (b.get(63) + 1));
        assert !k.equals(Key.of(b, 4, 4, 0));
        assert !k.equals(Key.of(a, 2, 8, 0)) && !k.equals(Key.of(a, 4, 4, 1));
        assert a.position() == 0 && a.limit() == 64;
    }

    static void roundTrip() throws Exception {
        Path dir = tmp();
        Store s = store(dir);
        Key k = Key.of(random(256, 2), 8, 8, 0);
        ByteBuffer payload = random(64, 3);
        s.put(k, BC3_FORMAT, payload);
        assert payload.position() == 0 && payload.remaining() == 64;
        flush();
        assert payload.equals(s.lookup(k));
        var hit = s.read(k);
        assert hit.format() == BC3_FORMAT && hit.payload().equals(payload);
        assert payload.equals(store(dir).lookup(k)) : "a new run finds it through the directory listing";
    }

    static void cacheStaleKeyMisses() throws Exception {
        Path dir = tmp();
        Key k = Key.of(random(256, 4), 8, 8, 0), other = Key.of(random(256, 5), 8, 8, 0);
        Store s = store(dir);
        s.put(k, BC3_FORMAT, random(64, 6));
        flush();
        Path renamed = Files.move(only(dir), dir.resolve(other.fileName()));
        assert store(dir).lookup(other) == null && !Files.exists(renamed);
    }

    static void cacheCorruptMisses() throws Exception {
        for (boolean cut : new boolean[] {false, true}) {
            Path dir = tmp();
            Key k = Key.of(random(256, 8), 8, 8, 0);
            Store s = store(dir);
            s.put(k, BC3_FORMAT, random(64, 9));
            flush();
            Path file = only(dir);
            byte[] bytes = Files.readAllBytes(file);
            if (cut) bytes = java.util.Arrays.copyOf(bytes, bytes.length - 10);
            else bytes[bytes.length - 1] ^= 1;
            Files.write(file, bytes);
            assert s.lookup(k) == null && !Files.exists(file) : "cut " + cut;
        }
    }

    static void notReadyMisses() throws Exception {
        Path dir = tmp();
        Key k = Key.of(random(256, 10), 8, 8, 0);
        store(dir).put(k, BC3_FORMAT, random(64, 11));
        flush();
        Store fresh = new Store(() -> dir, TexDiskCache.KIND_BC3);
        assert !fresh.ready() && fresh.lookup(k) == null : "the lookup that starts the index is a miss";
    }

    static void pruneLru() throws Exception {
        TexDiskCache.forgetStores();
        TexDiskCache.capBytes = 1 << 20;
        Path dir = tmp();
        Store s = store(dir);
        Key a = new Key(1, 1, 8, 8, 0), b = new Key(2, 2, 8, 8, 0), c = new Key(3, 3, 8, 8, 0);
        s.put(a, BC3_FORMAT, random(400 << 10, 1));
        s.put(b, BC3_FORMAT, random(400 << 10, 2));
        flush();
        assert s.lookup(a) != null;   // a is now the more recently used of the two
        s.put(c, BC3_FORMAT, random(400 << 10, 3));
        flush();
        assert s.lookup(b) == null && s.lookup(a) != null && s.lookup(c) != null;
        assert !Files.exists(dir.resolve(b.fileName()));
        TexDiskCache.capBytes = 2048L << 20;
    }

    static void queueCapDrops() throws Exception {
        Path dir = tmp(), file = dir.resolve("x.bin");
        assert !CacheDir.queueWrite(file, new byte[100], 99);
        flush();
        assert !Files.exists(file);
        assert CacheDir.queueWrite(file, new byte[100], 100);
        flush();
        assert Files.size(file) == 100;
    }

    static void cacheWriteFailureIsMiss() throws Exception {
        Path dir = tmp();
        Store s = store(dir);
        Key k = Key.of(random(256, 12), 8, 8, 0);
        assert dir.toFile().setWritable(false);
        try {
            s.put(k, BC3_FORMAT, random(64, 13));
            flush();
            assert s.lookup(k) == null && TexDiskCache.guard.on;
        } finally {
            dir.toFile().setWritable(true);
        }
    }

    /** Cached blocks outlive the build: a change in Bc3's output must change Bc3.VERSION, and this value with it. */
    static void encoderVersionPinned() {
        ByteBuffer src = random(32 * 32 * 4, 21);
        long h = TexDiskCache.hash64(Bc3.encode(src, 32, 32));
        assert Bc3.VERSION == 2 && h == 0xade9e5e41c42534fL : "Bc3 output hash 0x" + Long.toHexString(h);
    }

    static void encodeHitSameBytes() throws Exception {
        Path dir = tmp();
        Store was = TexDiskCache.bc3;
        boolean option = zombie.core.textures.TextureID.useCompressionOption;
        TexDiskCache.bc3 = store(dir);
        TexCompress.resetForTest();
        TexCompress.guard.on = true;
        TexCompress.s3tc = true;
        zombie.core.textures.TextureID.useCompressionOption = true;
        try {
            var cold = image();
            long hits = TexDiskCache.bc3Hits.get(), misses = TexDiskCache.bc3Misses.get();
            TexCompress.onImageExit(cold, false);
            flush();
            assert TexDiskCache.bc3Misses.get() == misses + 1 && TexDiskCache.bc3Hits.get() == hits;
            var warm = image();
            TexCompress.onImageExit(warm, false);
            assert TexDiskCache.bc3Hits.get() == hits + 1 && TexDiskCache.bc3Misses.get() == misses + 1;
            var a = TexCompress.encoded.get(cold).levels()[0].bc3;
            var b = TexCompress.encoded.get(warm).levels()[0].bc3;
            assert a.equals(b) && a.remaining() == Bc3.encodedSize(64, 64) && b.isDirect() && b.position() == 0;
        } finally {
            TexCompress.resetForTest();
            TexDiskCache.bc3 = was;
            zombie.core.textures.TextureID.useCompressionOption = option;
        }
    }

    // ---- part 2: the driver's own compressed bytes ----

    private static final int GL_COMPRESSED_RGBA = 34030, RGBA = 6408, UBYTE = 5121;

    /** Records what the cache asks of GL; "the driver" compresses a level to 16 bytes of its width. */
    static final class FakeGl implements TexCompress.Gl {
        int stock, readbacks, compressed = 1, error;
        final java.util.List<ByteBuffer> uploaded = new java.util.ArrayList<>();
        final java.util.List<Integer> formats = new java.util.ArrayList<>();
        int lastWidth, lastFormat;
        boolean stockPixels;
        public void texImage2D(int t, int l, int f, int w, int h, int b, int fmt, int ty, ByteBuffer p) { stock++; lastWidth = w; lastFormat = f; stockPixels = p != null; }
        public void compressedTexImage2D(int t, int l, int f, int w, int h, int b, ByteBuffer p) {
            formats.add(f);
            ByteBuffer copy = ByteBuffer.allocate(p.remaining()).put(p.duplicate()).flip();
            uploaded.add(copy);
        }
        public int getError() { return error; }
        public int probeCompressedFormat() { return BC3_FORMAT; }
        @Override public int getTexLevelParameteri(int target, int level, int name) {
            return name == 0x86A1 ? compressed : name == 0x1003 ? 0x83F1 : name == 0x86A0 ? 16 : 0;
        }
        @Override public boolean getCompressedTexImage(int target, int level, ByteBuffer out) {
            readbacks++;
            while (out.hasRemaining()) out.put((byte) lastWidth);
            out.flip();
            return true;
        }
    }

    /**
     * C-576: AMD's Windows driver keeps the generic format as DXT3. Next to our DXT5 levels that makes a texture GL draws black, so a level
     * that goes the driver's way asks for DXT5 by name, and a DXT3 level saved while the graphics-card encoder was off is not used.
     */
    static void oneFormatPerTexture() throws Exception {
        Store s = TexDiskCache.driverStore = driverStore(tmp(), "AMD");
        var img = mipImage();
        int levels = img.getMipMapCount();
        for (int i = 0; i < levels; i++) s.put(keyOf(img, i), 0x83F2, random(16, i));
        flush();
        FakeGl gl = new FakeGl();
        TexCompress.gl = gl;
        boolean was = TexCompress.s3tc;
        try {
            TexCompress.s3tc = false;
            upload(img, 0);
            assert gl.lastFormat == GL_COMPRESSED_RGBA : "texCompress off: the game's own call";
            TexCompress.s3tc = true;
            upload(img, 0);
            assert gl.lastFormat == BC3_FORMAT : "the driver is asked for DXT5 by name, was 0x" + Integer.toHexString(gl.lastFormat);
            TexCompress.texImage2D(0x0DE1, 0, 6408, 4, 4, 0, RGBA, UBYTE, ByteBuffer.allocateDirect(64));
            assert gl.lastFormat == 6408 : "an uncompressed texture stays one";

            TexDiskCache.prepare(img, true);
            TexDiskCache.beginUpload(img, true, levels);
            upload(img, levels - 1);
            assert gl.uploaded.isEmpty() && gl.lastFormat == BC3_FORMAT : "a saved DXT3 level next to DXT5 ones";
            TexDiskCache.endUpload();

            TexCompress.s3tc = false;
            Store mixed = TexDiskCache.driverStore = driverStore(tmp(), "AMD");
            for (int i = 0; i < levels; i++) mixed.put(keyOf(img, i), i == 0 ? BC3_FORMAT : 0x83F2, random(16, i));
            flush();
            TexDiskCache.prepare(img, true);
            TexDiskCache.beginUpload(img, true, levels);
            upload(img, 0);
            assert gl.uploaded.isEmpty() : "levels saved in two formats are not used at all";
        } finally {
            TexDiskCache.endUpload();
            TexCompress.s3tc = was;
        }
    }

    private static zombie.core.textures.ImageData mipImage() {
        var img = image();
        img.getMipMapData(0);
        return img;
    }

    /** Level 0 is ImageData's own data, as stock's no-mip upload takes it: getMipMapData(0) would build and premultiply. */
    private static zombie.core.textures.MipMapLevel levelOf(zombie.core.textures.ImageData img, int level) {
        return level == 0 ? img.getData() : img.getMipMapData(level);
    }

    private static void upload(zombie.core.textures.ImageData img, int level) {
        var l = levelOf(img, level);
        TexCompress.texImage2D(0x0DE1, level, GL_COMPRESSED_RGBA, l.width, l.height, 0, RGBA, UBYTE, l.getBuffer());
    }

    private static Store driverStore(Path dir, String driver) throws Exception {
        Store s = new Store(() -> dir, TexDiskCache.KIND_DRIVER);
        s.driver = driver;
        s.lookup(new Key(0, 0, 1, 1, 0));
        for (int i = 0; i < 500 && !s.ready(); i++) Thread.sleep(10);
        assert s.ready();
        return s;
    }

    private static Key keyOf(zombie.core.textures.ImageData img, int level) {
        var l = levelOf(img, level);
        return Key.of(l.getBuffer(), l.width, l.height, level);
    }

    static void driver() throws Exception {
        boolean option = zombie.core.textures.TextureID.useCompressionOption;
        Store was = TexDiskCache.driverStore;
        TexCompress.resetForTest();   // texCompress off: every upload is the driver's
        zombie.core.textures.TextureID.useCompressionOption = true;
        try {
            driverHitUploadsCompressed();
            driverPartialGoesStock();
            driverMissReadsBack();
            driverUncompressedNoWrite();
            cacheDriverChangeMisses();
            renderThreadNoHash();
            texCompressEntryNotPrepared();
            mipUploadOfRawKeyNotReadBack();
            level0MismatchKeepsRestStock();
            oneFormatPerTexture();
            skipDecode();
        } finally {
            TexDiskCache.setReplayCheckedForTest(false);
            TexDiskCache.endUpload();
            TexDiskCache.driverStore = was;
            TexCompress.resetForTest();
            zombie.core.textures.TextureID.useCompressionOption = option;
        }
    }

    static void driverHitUploadsCompressed() throws Exception {
        Store s = TexDiskCache.driverStore = driverStore(tmp(), "A");
        var img = mipImage();
        int levels = img.getMipMapCount();
        for (int i = 0; i < levels; i++) s.put(keyOf(img, i), 0x83F1, random(16, 100 + i));
        flush();
        TexDiskCache.prepare(img, true);
        FakeGl gl = new FakeGl();
        TexCompress.gl = gl;
        long hits = TexDiskCache.driverHits.get();
        TexDiskCache.beginUpload(img, true, levels);
        for (int i = 0; i < levels; i++) upload(img, i);
        TexDiskCache.endUpload();
        assert gl.stock == 0 && gl.uploaded.size() == levels && TexDiskCache.driverHits.get() == hits + levels : gl.stock + " " + gl.uploaded.size();
        for (int i = 0; i < levels; i++) assert gl.formats.get(i) == 0x83F1 && gl.uploaded.get(i).equals(random(16, 100 + i)) : "level " + i;
        TexDiskCache.beginUpload(img, true, levels);
        upload(img, 0);
        assert gl.stock == 1 : "the payloads go with the upload";
        TexDiskCache.endUpload();
    }

    static void driverPartialGoesStock() throws Exception {
        Store s = TexDiskCache.driverStore = driverStore(tmp(), "A");
        var img = mipImage();
        s.put(keyOf(img, 0), 0x83F1, random(16, 1));
        flush();
        TexDiskCache.prepare(img, true);
        FakeGl gl = new FakeGl();
        TexCompress.gl = gl;
        TexDiskCache.beginUpload(img, true, img.getMipMapCount());
        upload(img, 0);
        upload(img, 1);
        TexDiskCache.endUpload();
        assert gl.stock == 2 && gl.uploaded.isEmpty() : "all levels from the cache, or none";
        // more levels at upload than the worker keyed: none from the cache, even though level 0 is there
        TexDiskCache.prepare(img, false);
        TexDiskCache.beginUpload(img, true, img.getMipMapCount());
        upload(img, 0);
        TexDiskCache.endUpload();
        assert gl.stock == 3 && gl.uploaded.isEmpty();
    }

    static void driverMissReadsBack() throws Exception {
        Store s = TexDiskCache.driverStore = driverStore(tmp(), "A");
        var img = image();
        FakeGl gl = new FakeGl();
        TexCompress.gl = gl;
        long readbacks = TexDiskCache.readbacks.get();
        for (int round = 0; round < 2; round++) {
            TexDiskCache.prepare(img, false);
            TexDiskCache.beginUpload(img, false, 1);
            upload(img, 0);
            TexDiskCache.endUpload();
            flush();
        }
        assert gl.readbacks == 1 && TexDiskCache.readbacks.get() == readbacks + 1 : "read back once: " + gl.readbacks;
        var hit = s.read(keyOf(img, 0));
        assert hit != null && hit.format() == 0x83F1 && hit.payload().remaining() == 16 && hit.payload().get(0) == 64;
        assert gl.stock == 1 && gl.uploaded.size() == 1 : "the second upload came from the cache";
    }

    static void driverUncompressedNoWrite() throws Exception {
        Store s = TexDiskCache.driverStore = driverStore(tmp(), "A");
        var img = image();
        FakeGl gl = new FakeGl();
        gl.compressed = 0;
        TexCompress.gl = gl;
        TexDiskCache.prepare(img, false);
        TexDiskCache.beginUpload(img, false, 1);
        upload(img, 0);
        TexDiskCache.endUpload();
        flush();
        assert gl.stock == 1 && gl.readbacks == 0 && s.lookup(keyOf(img, 0)) == null;
    }

    static void cacheDriverChangeMisses() throws Exception {
        Path dir = tmp();
        var img = image();
        driverStore(dir, "A").put(keyOf(img, 0), 0x83F1, random(16, 2));
        flush();
        assert driverStore(dir, "A").lookup(keyOf(img, 0)) != null;
        assert driverStore(dir, "B").lookup(keyOf(img, 0)) == null;
    }

    static void renderThreadNoHash() throws Exception {
        TexDiskCache.driverStore = driverStore(tmp(), "A");
        var img = mipImage();
        FakeGl gl = new FakeGl();
        TexCompress.gl = gl;
        TexDiskCache.prepare(img, false);   // level 0 only
        long keys = TexDiskCache.keysMade.get();
        TexDiskCache.beginUpload(img, true, img.getMipMapCount());
        upload(img, 1);
        TexDiskCache.endUpload();
        upload(img, 0);   // outside any generateHwId
        assert gl.stock == 2 && gl.readbacks == 0 && TexDiskCache.keysMade.get() == keys;
    }

    /** texCompress's own blocks serve that texture: no second key, no preload. */
    static void texCompressEntryNotPrepared() throws Exception {
        TexDiskCache.driverStore = driverStore(tmp(), "A");
        var img = image();
        TexCompress.encoded.put(img, new TexCompress.Entry(new TexCompress.Level[0], false));
        long keys = TexDiskCache.keysMade.get();
        TexDiskCache.prepare(img, false);
        TexCompress.encoded.remove(img);
        assert TexDiskCache.keysMade.get() == keys;
    }

    /** The mip path premultiplies the very buffer the worker keyed: those pixels must never be stored under the raw key. */
    static void mipUploadOfRawKeyNotReadBack() throws Exception {
        Store s = TexDiskCache.driverStore = driverStore(tmp(), "A");
        var img = image();
        Key raw = keyOf(img, 0);
        TexDiskCache.prepare(img, false);
        img.getMipMapData(0);   // what generateHwId's mip path does before it uploads
        FakeGl gl = new FakeGl();
        TexCompress.gl = gl;
        TexDiskCache.beginUpload(img, true, img.getMipMapCount());
        upload(img, 0);
        TexDiskCache.endUpload();
        flush();
        assert gl.stock == 1 && gl.readbacks == 0 && s.lookup(raw) == null : "readbacks " + gl.readbacks;
    }

    static void level0MismatchKeepsRestStock() throws Exception {
        Store s = TexDiskCache.driverStore = driverStore(tmp(), "A");
        var img = mipImage();
        for (int i = 0; i < img.getMipMapCount(); i++) s.put(keyOf(img, i), 0x83F1, random(16, i));
        flush();
        TexDiskCache.prepare(img, true);
        FakeGl gl = new FakeGl();
        TexCompress.gl = gl;
        TexDiskCache.beginUpload(img, true, img.getMipMapCount());
        var l = img.getData();
        TexCompress.texImage2D(0x0DE1, 0, GL_COMPRESSED_RGBA, l.width, l.height, 0, RGBA, UBYTE, ByteBuffer.allocateDirect(l.width * l.height * 4));
        upload(img, 1);
        TexDiskCache.endUpload();
        assert gl.stock == 2 && gl.uploaded.isEmpty() : "cached " + gl.uploaded.size();
    }

    private static zombie.core.textures.ImageData image() {
        var img = new zombie.core.textures.ImageData(64, 64);
        var level = img.getData();
        level.getBuffer().put(0, random(level.width * level.height * 4, 31).array());
        return img;
    }

    // ---- texCompressSkipDecode ----

    static void skipDecode() throws Exception {
        boolean was = TexDiskCache.skipGuard.on;
        TexDiskCache.skipGuard.on = true;
        try {
            srcKeyChangesWithThePage();
            uploadKeepsThePage();
            truncatedEntryMisses();
            stubReplaysCachedLevels();
            stubRefusedWhenNothingFits();
            clickMaskComesBack();
            lostStubSendsNoPixels();
            stubOnlyForPackPages();
            skipDecodeOffIsStock();
        } finally {
            TexDiskCache.skipGuard.on = was;
        }
    }

    /** A PNG as a pack holds it, with bytes of the next page behind it. */
    private static byte[] packed(int seed, int behind) throws Exception {
        var out = new java.io.ByteArrayOutputStream();
        var d = new java.io.DataOutputStream(out);
        d.writeLong(0x89504E470D0A1A0AL);
        for (String type : new String[] {"IHDR", "IDAT", "IEND"}) {
            byte[] data = new byte[type.equals("IDAT") ? 4096 : type.equals("IHDR") ? 13 : 0];
            if (data.length > 13) new java.util.Random(seed).nextBytes(data);
            var crc = new java.util.zip.CRC32();
            crc.update(type.getBytes());
            crc.update(data);
            d.writeInt(data.length);
            d.writeBytes(type);
            d.write(data);
            d.writeInt((int) crc.getValue());
        }
        d.write(new byte[behind]);
        return out.toByteArray();
    }

    /** The game's page stream runs on to the end of the pack: reading it whole hashed up to 284 MB a page. */
    static void srcKeyChangesWithThePage() throws Exception {
        byte[] a = packed(7, 0), more = packed(7, 1 << 20);
        long k = TexDiskCache.srcKey(new java.io.ByteArrayInputStream(a), "p/x");
        var in = new java.io.ByteArrayInputStream(more);
        assert k != 0 && k == TexDiskCache.srcKey(in, "p/x") : "same page and name, same key, whatever follows it";
        assert in.available() == 1 << 20 : "nothing behind the picture is read";
        assert k != TexDiskCache.srcKey(new java.io.ByteArrayInputStream(packed(8, 0)), "p/x") : "other pixels";
        assert k != TexDiskCache.srcKey(new java.io.ByteArrayInputStream(a), "p/y") : "another name";
        for (int cut : new int[] {0, 7, 30, 2000, a.length - 1})
            assert TexDiskCache.srcKey(new java.io.ByteArrayInputStream(a, 0, cut), "p/x") == 0 : "cut at " + cut;
        assert TexDiskCache.srcKey(new java.io.ByteArrayInputStream(new byte[100]), "p/x") == 0 : "not a PNG";
    }

    /** The order of the game's generateHwId: the levels go up, it disposes the image, it returns. The record must be on disk after that. */
    static void uploadKeepsThePage() throws Exception {
        Store s = TexDiskCache.driverStore = driverStore(tmp(), "A");
        for (boolean fails : new boolean[] {false, true}) {
            long key = fails ? 78 : 77;
            var img = mipImage();
            int levels = img.getMipMapCount(), w = img.getWidth();
            Object task = new Object();
            TexDiskCache.srcByTask.put(task, key);
            TexDiskCache.onPackDecodedKey(task, img);
            TexDiskCache.prepare(img, true);
            TexCompress.gl = new FakeGl();
            TexDiskCache.onGenerateEnterForTest(img, true, levels);
            for (int i = 0; i < levels; i++) upload(img, i);
            if (!fails) { TexDiskCache.onDispose(img); img.dispose(); }   // the hook on dispose, then dispose
            TexDiskCache.endUpload();
            flush();
            var kept = TexDiskCache.readSrc(s, key);
            assert fails ? kept == null : kept != null && kept.width() == w && kept.keys().length == levels && kept.mips() : "fails " + fails + ": " + kept;
        }
    }

    private static TexDiskCache.SrcMeta metaOf(zombie.core.textures.ImageData img, boolean mips, int levels) {
        Key[] keys = new Key[levels];
        for (int i = 0; i < levels; i++) keys[i] = keyOf(img, i);
        return new TexDiskCache.SrcMeta(mips, img.getWidth(), img.getHeight(), img.isSolid(), keys, img.mask == null ? null : TexDiskCache.packMask(img.mask, img.getWidth(), img.getHeight()));
    }

    static void truncatedEntryMisses() throws Exception {
        Store s = driverStore(tmp(), "A");
        var img = mipImage();
        var meta = metaOf(img, true, img.getMipMapCount());
        byte[] file = TexDiskCache.srcBytes(s, meta);
        var back = TexDiskCache.parseSrc(file, "A");
        assert back != null && back.mips() && back.width() == meta.width() && back.keys().length == meta.keys().length && back.keys()[0].equals(meta.keys()[0]);
        assert TexDiskCache.parseSrc(java.util.Arrays.copyOf(file, file.length - 1), "A") == null : "a level file one byte short";
        byte[] flipped = file.clone();
        flipped[flipped.length / 2] ^= 1;
        assert TexDiskCache.parseSrc(flipped, "A") == null : "a flipped byte fails the check";
        assert TexDiskCache.parseSrc(file, "B") == null : "another driver";
        s.putSide(TexDiskCache.srcFileName(5L), file);
        flush();
        assert TexDiskCache.readSrc(s, 5L) != null && TexDiskCache.readSrc(s, 6L) == null : "a miss falls back to the decode";
    }

    static void stubReplaysCachedLevels() throws Exception {
        Store s = TexDiskCache.driverStore = driverStore(tmp(), "A");
        var img = mipImage();
        int levels = img.getMipMapCount();
        var meta = metaOf(img, true, levels);
        for (int i = 0; i < levels; i++) s.put(meta.keys()[i], 0x83F1, random(16, 300 + i));
        flush();
        TexDiskCache.setReplayCheckedForTest(true);
        var stub = TexDiskCache.makeStub(meta, 4 | 64, "p/x");
        assert stub != null && TexDiskCache.isStub(stub) && stub.getMipMapCount() == levels : "the stub has the real level count";
        assert stub.getWidthHW() == img.getWidthHW() && stub.getHeightHW() == img.getHeightHW();
        FakeGl gl = new FakeGl();
        TexCompress.gl = gl;
        TexDiskCache.onGenerateEnterForTest(stub, true, levels);
        for (int i = 0; i < levels; i++) upload(stub, i);
        TexDiskCache.endUpload();
        assert gl.stock == 0 && gl.uploaded.size() == levels : "every level is the cached block, none stock: " + gl.stock;
        for (int i = 0; i < levels; i++) assert gl.uploaded.get(i).equals(random(16, 300 + i)) : "level " + i;
        TexDiskCache.prepare(stub, true);
        assert TexDiskCache.isStub(stub) : "prepare leaves a stub alone";
    }

    static void stubRefusedWhenNothingFits() throws Exception {
        Store s = TexDiskCache.driverStore = driverStore(tmp(), "A");
        var img = mipImage();
        int levels = img.getMipMapCount();
        var meta = metaOf(img, true, levels);
        for (int i = 0; i < levels - 1; i++) s.put(meta.keys()[i], 0x83F1, random(16, 400 + i));   // the last level is missing
        flush();
        TexDiskCache.setReplayCheckedForTest(true);
        assert TexDiskCache.makeStub(meta, 4 | 64, "p/x") == null : "a missing level is a miss";
        s.put(meta.keys()[levels - 1], 0x83F1, random(16, 499));
        flush();
        assert TexDiskCache.makeStub(meta, 4 | 64 | 128, "p/x") == null : "a size-limited upload reads the pixels";
        assert TexDiskCache.makeStub(meta, 4, "p/x") == null : "the meta was for the mip path";
        TexDiskCache.setReplayCheckedForTest(false);
        assert TexDiskCache.makeStub(meta, 4 | 64, "p/x") == null : "not before the first cached upload was checked";
        TexDiskCache.setReplayCheckedForTest(true);
        assert TexDiskCache.makeStub(meta, 4 | 64, "p/x") != null : "all there: a stub";
    }

    /** Every page of the game's own packs has a click mask: without it the skip never acted. */
    static void clickMaskComesBack() throws Exception {
        for (int[] size : new int[][] {{1, 1}, {31, 3}, {32, 4}, {33, 5}, {1000, 77}}) {
            var mask = new zombie.core.utils.BooleanGrid(size[0], size[1]);
            var rnd = new java.util.Random(size[0]);
            for (int y = 0; y < size[1]; y++) for (int x = 0; x < size[0]; x++) mask.setValue(x, y, rnd.nextInt(3) == 0);
            byte[] packed = TexDiskCache.packMask(mask, size[0], size[1]);
            var back = TexDiskCache.unpackMask(packed, size[0], size[1]);
            for (int y = 0; y < size[1]; y++) for (int x = 0; x < size[0]; x++)
                assert back.getValue(x, y) == mask.getValue(x, y) : size[0] + "x" + size[1] + " at " + x + "," + y;
            assert TexDiskCache.unpackMask(packed, size[0], size[1] + 1) == null && TexDiskCache.unpackMask(new byte[] {1, 2, 3}, size[0], size[1]) == null : "another size or broken bytes";
            if (size[1] > 1) assert TexDiskCache.unpackMask(packed, size[0], size[1] - 1) == null : "a longer mask than the page";
        }
        Store s = TexDiskCache.driverStore = driverStore(tmp(), "A");
        var img = mipImage();
        img.mask = new zombie.core.utils.BooleanGrid(img.getWidth(), img.getHeight());
        img.mask.setValue(1, 2, true);
        int levels = img.getMipMapCount();
        var meta = metaOf(img, true, levels);
        for (int i = 0; i < levels; i++) s.put(meta.keys()[i], 0x83F1, random(16, 600 + i));
        s.putSide(TexDiskCache.srcFileName(9L), TexDiskCache.srcBytes(s, meta));
        flush();
        TexDiskCache.setReplayCheckedForTest(true);
        var stub = TexDiskCache.makeStub(TexDiskCache.readSrc(s, 9L), 4 | 64, "p/x");
        assert stub != null && stub.mask.getValue(1, 2) && !stub.mask.getValue(2, 1) : "the page's mask, from the disk";
        assert TexDiskCache.makeStub(new TexDiskCache.SrcMeta(true, meta.width(), meta.height(), false, meta.keys(), new byte[] {7}), 4 | 64, "p/x") == null : "a broken mask: the decode";
        var plain = TexDiskCache.parseSrc(TexDiskCache.srcBytes(s, new TexDiskCache.SrcMeta(true, meta.width(), meta.height(), false, meta.keys(), null)), "A");
        assert plain != null && plain.mask() == null && TexDiskCache.makeStub(plain, 4 | 64, "p/x").mask == null : "a page without one";
    }

    /** A placeholder's buffers hold four bytes: a stock upload of them would make the driver read past their end. */
    static void lostStubSendsNoPixels() throws Exception {
        Store s = TexDiskCache.driverStore = driverStore(tmp(), "A");
        var img = mipImage();
        int levels = img.getMipMapCount();
        var meta = metaOf(img, true, levels);
        for (int i = 0; i < levels; i++) s.put(meta.keys()[i], 0x83F1, random(16, 700 + i));
        flush();
        TexDiskCache.setReplayCheckedForTest(true);
        var stub = TexDiskCache.makeStub(meta, 4 | 64, "p/x");
        FakeGl gl = new FakeGl();
        TexCompress.gl = gl;
        boolean was = TexDiskCache.guard.on;
        TexDiskCache.guard.on = false;   // the cache failed somewhere else between the load and this upload
        try {
            TexDiskCache.onGenerateEnterForTest(stub, true, levels);
            for (int i = 0; i < levels; i++) upload(stub, i);
            TexDiskCache.endUpload();
            assert gl.stock == 0 && gl.uploaded.size() == levels : "its blocks still go up: " + gl.stock;
        } finally { TexDiskCache.guard.on = was; }
        TexDiskCache.onGenerateEnterForTest(stub, true, levels + 1);   // not the upload it was made for
        gl.stockPixels = false;
        upload(stub, 0);
        TexDiskCache.endUpload();
        assert gl.stock == 1 && !gl.stockPixels : "the size, and no pixels";
    }

    static void stubOnlyForPackPages() {
        for (Class<?> c : LoadPatches.class.getDeclaredClasses()) {
            var patch = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
            if (patch == null) continue;
            var uses = c.getAnnotation(Uses.class);
            if (uses != null && java.util.Arrays.asList(uses.value()).contains("texCompressSkipDecode"))
                assert patch.className().equals("zombie.asset.FileTask_LoadPackImage") : "the image-file path never stubs: " + patch.className();
        }
    }

    static void skipDecodeOffIsStock() {
        TexDiskCache.skipGuard.on = false;
        assert TexDiskCache.onPackEnter(new Object()) == null : "off: no stub, no read";
    }
}
