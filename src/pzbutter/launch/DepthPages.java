package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.utils.NativeImage;
import zombie.tileDepth.TileDepthTexture;
import zombie.tileDepth.TilesetDepthTexture;

/**
 * tileDepthCache: at every start the game unpacks 219 pictures with the depth of each map tile, 757 million pixels, though three tiles in four are
 * empty: seven seconds of processor time. The first start keeps the filled tiles, one byte per pixel, packed, about 8 MB in all; later starts read
 * those and hand each tile to the game's own loader, so everything after the unpacking is the game's. A picture that changed (size or date) is
 * unpacked again.
 */
@On(Threads.Kind.ANY)
public final class DepthPages {
    private DepthPages() {}

    public static final Guard guard = new Guard("tileDepthCache");
    private static MethodHandle tileLoad;

    @Guarded("guard")
    static void init() {
        tileLoad = Game.method(TileDepthTexture.class, "load", MethodType.methodType(void.class, float[].class, ByteBuffer.class, int.class, int.class, int.class));
        if (tileLoad != null) guard.arm();
    }

    /** One picture: which tiles are filled, their pixels (the blue value, 0 for see-through), and where a 0 is a solid pixel after all. */
    record Page(int cols, int rows, boolean[] full, byte[] pixels, int[] solidZero) {}

    static Page of(ByteBuffer rgba, int width, int height, int tw, int th) {
        int cols = width / tw, rows = height / th, filled = 0, tileLen = tw * th;
        ByteBuffer d = rgba.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        boolean[] full = new boolean[cols * rows];
        byte[] out = new byte[Math.max(1, (cols * rows + 3) / 4) * tileLen];
        int outLen = 0;
        int[] zeros = new int[16];
        int zCount = 0;
        int rowStride = width * 4;
        boolean evenTw = (tw & 1) == 0;
        for (int t = 0; t < full.length; t++) {
            int left = (t % cols) * tw, top = (t / cols) * th;
            // Fast 64-bit empty-tile check: ~75% of depth-atlas tiles have alpha == 0 on every pixel.
            if (evenTw) {
                long acc = 0L;
                for (int y = 0, base = (top * width + left) * 4; y < th && acc == 0L; y++, base += rowStride) {
                    for (int x = 0; x < tw; x += 2) acc |= d.getLong(base + x * 4) & 0xFF000000_FF000000L;
                }
                if (acc == 0L) continue;
            }
            if (outLen + tileLen > out.length) out = java.util.Arrays.copyOf(out, Math.max(out.length * 2, outLen + tileLen));
            int dstBase = outLen;
            boolean any = false;
            for (int y = 0, i = dstBase, base = (top * width + left) * 4; y < th; y++, base += rowStride) {
                for (int x = 0, o = base; x < tw; x++, i++, o += 4) {
                    int v = d.getInt(o);
                    if ((v >>> 24) != 0) {
                        byte b = (byte) (v >>> 16);
                        out[i] = b;
                        any = true;
                        if (b == 0) {
                            if (zCount == zeros.length) zeros = java.util.Arrays.copyOf(zeros, zeros.length * 2);
                            zeros[zCount++] = i;
                        }
                    } else {
                        out[i] = 0;
                    }
                }
            }
            if (!any) continue;
            full[t] = true;
            filled++;
            outLen += tileLen;
        }
        return new Page(cols, rows, full, outLen == out.length ? out : java.util.Arrays.copyOf(out, outLen),
            zCount == 0 ? EMPTY_INTS : java.util.Arrays.copyOf(zeros, zCount));
    }

    private static final int[] EMPTY_INTS = new int[0];

    private static final int MAGIC = 0x50444C32, HEAD = 24;
    private static final ThreadLocal<Inflater> INFLATER = ThreadLocal.withInitial(Inflater::new);
    private static final ThreadLocal<Deflater> DEFLATER = ThreadLocal.withInitial(() -> new Deflater(1));
    private static final ThreadLocal<byte[]> TAIL_PROBE = ThreadLocal.withInitial(() -> new byte[1]);

    private static final class PutScratch {
        float[] floats;
        int[] colours;
        ByteBuffer rgba;
        java.nio.IntBuffer rgbaInts;

        void ensure(int n) {
            if (floats != null && floats.length == n) return;
            floats = new float[n];
            colours = new int[n];
            rgba = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.LITTLE_ENDIAN);
            rgbaInts = rgba.asIntBuffer();
        }
    }
    private static final ThreadLocal<PutScratch> PUT_SCRATCH = ThreadLocal.withInitial(PutScratch::new);

    static byte[] pack(Page p) {
        ByteBuffer raw = ByteBuffer.allocate(p.full.length + p.pixels.length + 4 * p.solidZero.length);
        for (boolean f : p.full) raw.put((byte) (f ? 1 : 0));
        raw.put(p.pixels);
        for (int i : p.solidZero) raw.putInt(i);
        Deflater z = DEFLATER.get();
        z.reset();
        z.setInput(raw.array());
        z.finish();
        byte[] out = new byte[raw.capacity() + raw.capacity() / 1000 + 64];
        int n = z.deflate(out);
        return ByteBuffer.allocate(HEAD + n).putInt(MAGIC).putInt(p.cols).putInt(p.rows).putInt(p.pixels.length).putInt(p.solidZero.length).putInt(raw.capacity())
            .put(out, 0, n).array();
    }

    private static final int[] COLOR_LUT = buildColorLut();
    private static int[] buildColorLut() {
        int[] t = new int[256];
        for (int b = 1; b < 256; b++) t[b] = 0xFF000000 | (b * 0x010101);
        return t;
    }

    /** Null for anything that is not a whole, undamaged page (zlib's own checksum is tested). Inflates directly into target arrays (zero copyOfRange). */
    static Page unpack(byte[] b, int tilePixels) {
        if (b.length < HEAD) return null;
        ByteBuffer in = ByteBuffer.wrap(b);
        if (in.getInt() != MAGIC) return null;
        int cols = in.getInt(), rows = in.getInt(), pixelsLen = in.getInt(), zeros = in.getInt(), size = in.getInt();
        int tiles = cols * rows;
        if (cols < 0 || rows < 0 || cols > 1024 || rows > 4096 || pixelsLen < 0 || pixelsLen > (long) tiles * tilePixels || zeros < 0 || zeros > pixelsLen
            || size != tiles + pixelsLen + 4L * zeros) return null;
        byte[] header = new byte[tiles];
        byte[] pixels = new byte[pixelsLen];
        byte[] zeroBytes = zeros > 0 ? new byte[4 * zeros] : null;
        Inflater z = INFLATER.get();
        z.reset();
        try {
            z.setInput(b, HEAD, b.length - HEAD);
            if (!inflateExact(z, header, tiles) || !inflateExact(z, pixels, pixelsLen)) return null;
            if (zeros > 0 && !inflateExact(z, zeroBytes, 4 * zeros)) return null;
            if (!z.finished() && (z.inflate(TAIL_PROBE.get()) != 0 || !z.finished())) return null;
        } catch (java.util.zip.DataFormatException e) { return null; }
        boolean[] full = new boolean[tiles];
        int n = 0;
        for (int i = 0; i < tiles; i++) if (full[i] = header[i] != 0) n++;
        if (pixelsLen != n * tilePixels) return null;
        int[] solidZero = new int[zeros];
        if (zeros > 0) {
            ByteBuffer.wrap(zeroBytes).asIntBuffer().get(solidZero);
            for (int i : solidZero) if (i < 0 || i >= pixelsLen) return null;
        }
        return new Page(cols, rows, full, pixels, solidZero);
    }

    private static boolean inflateExact(Inflater z, byte[] dst, int want) throws java.util.zip.DataFormatException {
        int n = 0;
        while (n < want) {
            int k = z.inflate(dst, n, want - n);
            if (k <= 0) return false;
            n += k;
        }
        return true;
    }

    static Supplier<Path> dir = () -> CacheDir.of("tiledepth", "1");
    static final AtomicInteger hits = new AtomicInteger(), misses = new AtomicInteger();

    static Path file(Path dir, Path png, int tw, int th) throws java.io.IOException {
        var attr = Files.readAttributes(png, java.nio.file.attribute.BasicFileAttributes.class);
        return file(dir, png, attr.size(), attr.lastModifiedTime().toMillis(), tw, th);
    }

    private static Path file(Path dir, Path png, long size, long mtime, int tw, int th) {
        String k = png + "|" + size + "|" + mtime + "|" + tw + "x" + th;
        return dir.resolve(Long.toHexString(CacheDir.hash64(k, 1)) + Long.toHexString(CacheDir.hash64(k, 2)) + ".depth");
    }

    /** In place of the picture's load: true when its tiles are loaded. False leaves it all to the game. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean load(Object tileset) throws Throwable {
        TilesetDepthTexture s = (TilesetDepthTexture) tileset;
        int tw = s.getTileWidth(), th = s.getTileHeight();
        Path d = dir.get(), png = Path.of(s.getAbsoluteFileName());
        if (d == null) return false;
        java.nio.file.attribute.BasicFileAttributes attr;
        try { attr = Files.readAttributes(png, java.nio.file.attribute.BasicFileAttributes.class); }
        catch (java.io.IOException e) { return false; }
        if (!attr.isRegularFile()) return false;
        Path f = file(d, png, attr.size(), attr.lastModifiedTime().toMillis(), tw, th);
        Page p = null;
        try { p = unpack(Files.readAllBytes(f), tw * th); } catch (java.nio.file.NoSuchFileException ignored) {}
        if (p != null) hits.incrementAndGet();
        else {
            misses.incrementAndGet();
            try (NativeImage image = NativeImage.read(png.toString(), false)) {
                if (image == null) return false;
                p = of(image.pixels(), image.width(), image.height(), tw, th);
            }
            CacheDir.queueWrite(f, pack(p), 64L << 20);
        }
        put(s, p, tw, th);
        return true;
    }

    /** The filled tile that starts at {@code at} as the picture had it (alpha and blue; the game reads nothing else). Branchless LUT. */
    static int colours(Page p, int at, int zero, int[] to) {
        byte[] px = p.pixels;
        int[] lut = COLOR_LUT;
        for (int i = 0, n = to.length; i < n; i++) to[i] = lut[px[at + i] & 255];
        int[] sz = p.solidZero;
        int end = at + to.length;
        while (zero < sz.length && sz[zero] < end) to[sz[zero++] - at] = 0xFF000000;
        return zero;
    }

    private static void put(TilesetDepthTexture s, Page p, int tw, int th) throws Throwable {
        PutScratch sc = PUT_SCRATCH.get();
        sc.ensure(tw * th);
        float[] floats = sc.floats;
        int[] colours = sc.colours;
        ByteBuffer rgba = sc.rgba;
        java.nio.IntBuffer rgbaInts = sc.rgbaInts;
        int at = 0, zero = 0;
        for (int row = 0; row < s.getRows(); row++) for (int col = 0; col < s.getColumns(); col++) {
            TileDepthTexture tile = s.getOrCreateTile(col, row);
            if (col >= p.cols || row >= p.rows) continue;
            boolean full = p.full[row * p.cols + col];
            if (!full && tile.isEmpty()) continue;   // a new tile is empty already
            if (full) { zero = colours(p, at, zero, colours); at += colours.length; }
            else java.util.Arrays.fill(colours, 0);
            rgbaInts.clear();
            rgbaInts.put(colours);
            tileLoad.invokeExact(tile, floats, rgba, tw * 4, 0, 0);
        }
    }

    @Patch(className = "zombie.tileDepth.TilesetDepthTexture", methodName = "load", strictMatch = true)
    @Uses({"tileDepthCache"})
    public static class Load {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) throws Throwable { return load(self); }
    }
}
