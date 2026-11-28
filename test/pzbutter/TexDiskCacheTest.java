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
        assert Bc3.VERSION == 1 && h == 0x87f4b3c76d47d923L : "Bc3 output hash 0x" + Long.toHexString(h);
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

    private static zombie.core.textures.ImageData image() {
        var img = new zombie.core.textures.ImageData(64, 64);
        var level = img.getData();
        level.getBuffer().put(0, random(level.width * level.height * 4, 31).array());
        return img;
    }
}
