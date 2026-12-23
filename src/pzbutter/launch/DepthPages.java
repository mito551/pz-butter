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
        int cols = width / tw, rows = height / th, filled = 0;
        ByteBuffer d = rgba.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        boolean[] full = new boolean[cols * rows];
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        java.util.stream.IntStream.Builder zeros = java.util.stream.IntStream.builder();
        byte[] tile = new byte[tw * th];
        for (int t = 0; t < full.length; t++) {
            int left = t % cols * tw, top = t / cols * th;
            boolean any = false;
            for (int y = 0, i = 0; y < th; y++) for (int x = 0, o = ((top + y) * width + left) * 4; x < tw; x++, i++, o += 4) {
                int v = d.getInt(o);
                boolean solid = v >>> 24 != 0;
                tile[i] = solid ? (byte) (v >>> 16) : 0;
                if (solid) { any = true; if (tile[i] == 0) zeros.add(filled * tile.length + i); }
            }
            if (!any) continue;
            full[t] = true;
            filled++;
            out.write(tile, 0, tile.length);
        }
        return new Page(cols, rows, full, out.toByteArray(), zeros.build().toArray());
    }

    private static final int MAGIC = 0x50444C32, HEAD = 24;

    static byte[] pack(Page p) {
        ByteBuffer raw = ByteBuffer.allocate(p.full.length + p.pixels.length + 4 * p.solidZero.length);
        for (boolean f : p.full) raw.put((byte) (f ? 1 : 0));
        raw.put(p.pixels);
        for (int i : p.solidZero) raw.putInt(i);
        Deflater z = new Deflater(6);
        try {
            z.setInput(raw.array());
            z.finish();
            byte[] out = new byte[raw.capacity() + raw.capacity() / 1000 + 64];
            int n = z.deflate(out);
            return ByteBuffer.allocate(HEAD + n).putInt(MAGIC).putInt(p.cols).putInt(p.rows).putInt(p.pixels.length).putInt(p.solidZero.length).putInt(raw.capacity())
                .put(out, 0, n).array();
        } finally { z.end(); }
    }

    /** Null for anything that is not a whole, undamaged page (zlib's own checksum is tested). */
    static Page unpack(byte[] b, int tilePixels) {
        ByteBuffer in = ByteBuffer.wrap(b);
        if (b.length < HEAD || in.getInt() != MAGIC) return null;
        int cols = in.getInt(), rows = in.getInt(), pixels = in.getInt(), zeros = in.getInt(), size = in.getInt();
        if (cols < 0 || rows < 0 || cols > 1024 || rows > 4096 || pixels < 0 || pixels > (long) cols * rows * tilePixels || zeros < 0 || zeros > pixels
            || size != cols * rows + pixels + 4L * zeros) return null;
        byte[] raw = new byte[size];
        Inflater z = new Inflater();
        try {
            z.setInput(b, HEAD, b.length - HEAD);
            int n = 0;
            while (n < size) { int k = z.inflate(raw, n, size - n); if (k <= 0) return null; n += k; }
            if (!z.finished() && (z.inflate(new byte[1]) != 0 || !z.finished())) return null;
        } catch (java.util.zip.DataFormatException e) { return null; }
        finally { z.end(); }
        boolean[] full = new boolean[cols * rows];
        int n = 0;
        for (int i = 0; i < full.length; i++) if (full[i] = raw[i] != 0) n++;
        if (pixels != n * tilePixels) return null;
        int[] solidZero = new int[zeros];
        ByteBuffer.wrap(raw, full.length + pixels, 4 * zeros).asIntBuffer().get(solidZero);
        for (int i : solidZero) if (i < 0 || i >= pixels) return null;
        return new Page(cols, rows, full, java.util.Arrays.copyOfRange(raw, full.length, full.length + pixels), solidZero);
    }

    static Supplier<Path> dir = () -> CacheDir.of("tiledepth", "1");
    static final AtomicInteger hits = new AtomicInteger(), misses = new AtomicInteger();

    static Path file(Path dir, Path png, int tw, int th) throws java.io.IOException {
        String k = png + "|" + Files.size(png) + "|" + Files.getLastModifiedTime(png).toMillis() + "|" + tw + "x" + th;
        return dir.resolve(Long.toHexString(CacheDir.hash64(k, 1)) + Long.toHexString(CacheDir.hash64(k, 2)) + ".depth");
    }

    /** In place of the picture's load: true when its tiles are loaded. False leaves it all to the game. */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean load(Object tileset) throws Throwable {
        TilesetDepthTexture s = (TilesetDepthTexture) tileset;
        int tw = s.getTileWidth(), th = s.getTileHeight();
        Path d = dir.get(), png = Path.of(s.getAbsoluteFileName());
        if (d == null || !Files.isRegularFile(png)) return false;
        Path f = file(d, png, tw, th);
        Page p = Files.isRegularFile(f) ? unpack(Files.readAllBytes(f), tw * th) : null;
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

    /** The filled tile that starts at {@code at} as the picture had it (alpha and blue; the game reads nothing else). Returns the next solid zero to use. */
    static int colours(Page p, int at, int zero, int[] to) {
        for (int i = 0; i < to.length; i++) { int b = p.pixels[at + i] & 255; to[i] = b == 0 ? 0 : 0xFF000000 | b * 0x010101; }
        while (zero < p.solidZero.length && p.solidZero[zero] < at + to.length) to[p.solidZero[zero++] - at] = 0xFF000000;
        return zero;
    }

    private static void put(TilesetDepthTexture s, Page p, int tw, int th) throws Throwable {
        float[] floats = new float[tw * th];
        int[] colours = new int[tw * th];
        ByteBuffer rgba = ByteBuffer.allocateDirect(tw * th * 4).order(ByteOrder.LITTLE_ENDIAN);
        int at = 0, zero = 0;
        for (int row = 0; row < s.getRows(); row++) for (int col = 0; col < s.getColumns(); col++) {
            TileDepthTexture tile = s.getOrCreateTile(col, row);
            if (col >= p.cols || row >= p.rows) continue;
            boolean full = p.full[row * p.cols + col];
            if (!full && tile.isEmpty()) continue;   // a new tile is empty already
            if (full) { zero = colours(p, at, zero, colours); at += colours.length; }
            else java.util.Arrays.fill(colours, 0);
            rgba.asIntBuffer().put(colours);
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
