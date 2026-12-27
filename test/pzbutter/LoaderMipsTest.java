package pzbutter;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.function.IntUnaryOperator;

import zombie.core.textures.ImageData;
import zombie.core.textures.MipMapLevel;

/** mipsOnLoader (Plan 35 Task 6). */
final class LoaderMipsTest {
    static void run() throws Exception {
        LoaderMips.guard.arm();
        boolean was = LoaderMips.guard.on;
        IntUnaryOperator size = LoaderMips.maxSize;
        LoaderMips.guard.on = true;
        LoaderMips.maxSize = flags -> 128;
        try {
            mipPathPredicate();
            sameBytesAsRenderThread();
            oversizeLeftStock();
            shrinkLateIsLimitMaxSize();
            limitOnlyWithLimitFlags();
            noFlagsNoBuild();
            mapCleared();
            differingFlagsSkipped();
            offBuildsNothing();
            texCompressEncodesMips();
        } finally {
            LoaderMips.guard.on = was;
            LoaderMips.maxSize = size;
            LoaderMips.resetForTest();
        }
    }

    static void mipPathPredicate() {
        assert LoaderMips.mipPath(64) && !LoaderMips.mipPath(64 | 16) && !LoaderMips.mipPath(0) && !LoaderMips.mipPath(16);
        assert !LoaderMips.mipPath(64 | 512) : "a depth texture takes another upload";
    }

    private static byte[] png(int side) throws Exception {
        var image = new java.awt.image.BufferedImage(side, side, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var r = new java.util.Random(side);
        for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) image.setRGB(x, y, r.nextInt(4) == 0 ? 0 : r.nextInt());
        var out = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static ImageData decode(byte[] png) throws Exception {
        return new ImageData(new ByteArrayInputStream(png), false);
    }

    private static Object task(String path) {
        return new zombie.asset.FileTask_LoadImageData(path, null, null);
    }

    private static java.lang.reflect.Field imageDataField(String name) throws Exception {
        var f = ImageData.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static boolean built(ImageData d) throws Exception {
        return imageDataField("mipMaps").get(d) != null;
    }

    private static byte[] bytes(MipMapLevel l) {
        byte[] b = new byte[l.width * l.height * 4];
        l.getBuffer().get(0, b);
        return b;
    }

    static void sameBytesAsRenderThread() throws Exception {
        byte[] png = png(64);
        ImageData worker = decode(png), stock = decode(png);
        LoaderMips.remember("a.png", 64);
        boolean[] did = {false};
        Thread t = new Thread(() -> did[0] = LoaderMips.onImageExit(task("a.png"), worker));
        t.start();
        t.join();
        assert did[0] && built(worker);
        stock.getMipMapData(0);
        assert worker.getMipMapCount() == stock.getMipMapCount() && stock.getMipMapCount() > 1;
        for (int i = 0; i < stock.getMipMapCount(); i++)
            assert java.util.Arrays.equals(bytes(worker.getMipMapData(i)), bytes(stock.getMipMapData(i))) : "level " + i;
    }

    static void oversizeLeftStock() throws Exception {
        ImageData d = decode(png(256));
        byte[] before = bytes(d.getData());
        LoaderMips.remember("big.png", 64 | 128);
        assert !LoaderMips.onImageExit(task("big.png"), d);
        assert !built(d) && java.util.Arrays.equals(before, bytes(d.getData()));
    }

    /** C-298: the loader-side shrink is the first level that fits, same bytes as that level of an untouched copy. */
    static void shrinkLateIsLimitMaxSize() throws Exception {
        IntUnaryOperator prev = LoaderMips.maxSize;
        LoaderMips.maxSize = flags -> 64;
        try {
            ImageData d = decode(png(256)), ref = decode(png(256));
            LoaderMips.remember("shrink.png", 64 | 128);
            assert !LoaderMips.onImageExit(task("shrink.png"), d);
            ImageData out = (ImageData) LoaderMips.shrinkLate(d);
            assert out != null && out.getWidth() == 64 && out.getHeight() == 64 && out.alphaPaddingDone;
            ref.preserveTransparentColor = true;
            assert java.util.Arrays.equals(bytes(out.getData()), bytes(ref.getMipMapData(2)));
            assert LoaderMips.shrinkLate(out) == null : "nothing set aside the second time";
            LoaderMips.remember("shrink-nomips.png", 128);   // mipmaps off in the options: no flag 64, the game still limits the size
            assert !LoaderMips.onImageExit(task("shrink-nomips.png"), d = decode(png(256)));
            out = (ImageData) LoaderMips.shrinkLate(d);
            assert out != null && out.getWidth() == 64 && java.util.Arrays.equals(bytes(out.getData()), bytes(ref.getMipMapData(2)));
        } finally { LoaderMips.maxSize = prev; }
    }

    static void limitOnlyWithLimitFlags() throws Exception {
        LoaderMips.remember("nolimit.png", 64);
        assert LoaderMips.onImageExit(task("nolimit.png"), decode(png(256))) : "no limit flag: no size limit";
    }

    static void noFlagsNoBuild() throws Exception {
        ImageData d = decode(png(32));
        String before = LoaderMips.stats();
        assert !LoaderMips.onImageExit(task("unknown.png"), d) && !built(d);
        assert !before.equals(LoaderMips.stats()) : "counted";
    }

    static void mapCleared() throws Exception {
        LoaderMips.remember("once.png", 64);
        assert !LoaderMips.onImageExit(task("once.png"), null) : "a failed load";
        assert !LoaderMips.onImageExit(task("once.png"), decode(png(32))) : "the entry went with the failed load";
    }

    static void differingFlagsSkipped() throws Exception {
        LoaderMips.remember("two.png", 64);
        LoaderMips.remember("two.png", 0);
        ImageData first = decode(png(32)), second = decode(png(32));
        assert !LoaderMips.onImageExit(task("two.png"), first) && !LoaderMips.onImageExit(task("two.png"), second);
        assert !built(first) && !built(second) : "neither load can tell which flags are its own";
        LoaderMips.remember("same.png", 64);
        LoaderMips.remember("same.png", 64);
        assert LoaderMips.onImageExit(task("same.png"), decode(png(32)));
    }

    static void offBuildsNothing() throws Exception {
        LoaderMips.guard.on = false;
        try {
            LoaderMips.remember("off.png", 64);
            ImageData d = decode(png(32));
            assert !LoaderMips.onImageExit(task("off.png"), d) && !built(d);
        } finally {
            LoaderMips.guard.on = true;
        }
    }

    static void texCompressEncodesMips() throws Exception {
        boolean option = zombie.core.textures.TextureID.useCompressionOption;
        TexCompress.resetForTest();
        TexCompress.guard.on = true;
        TexCompress.s3tc = true;
        zombie.core.textures.TextureID.useCompressionOption = true;
        try {
            ImageData d = decode(png(64));
            LoaderMips.remember("c.png", 64);
            boolean chain = LoaderMips.onImageExit(task("c.png"), d);
            TexCompress.onImageExit(d, chain);
            var entry = TexCompress.encoded.get(d);
            assert entry != null && entry.mips() && entry.levels().length == d.getMipMapCount() : String.valueOf(entry);
        } finally {
            TexCompress.resetForTest();
            zombie.core.textures.TextureID.useCompressionOption = option;
        }
    }
}
