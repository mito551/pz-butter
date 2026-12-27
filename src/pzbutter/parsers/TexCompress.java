package pzbutter;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.WeakHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Plan 11e (texCompress): with the game's textureCompression option, the driver compresses each texture inside glTexImage2D on
 * the render thread. The file-pool threads BC3-encode the decoded ImageData instead (the FileTask call() exits), and TexTransform
 * routes generateHwId's three glTexImage2D calls here, where a level with a matching entry goes up with glCompressedTexImage2D.
 * Anything that does not match exactly takes stock's call.
 */
public final class TexCompress {
    private TexCompress() {}

    public static final Guard guard = new Guard("texCompress");
    private static final int BC3_FORMAT = 0x83F3;   // GL_COMPRESSED_RGBA_S3TC_DXT5_EXT
    /**
     * The upload can take the blocks, decided at the first generateHwId (render thread) by {@link #decideReady}: the rewrite is in,
     * the GPU has S3TC, and the driver itself stores GL_COMPRESSED_RGBA as S3TC. false: nothing is encoded.
     */
    public static volatile boolean s3tc = false;
    private static volatile boolean s3tcKnown = false;
    /** Why {@link #s3tc} is false, for the summary; the driver's format for GL_COMPRESSED_RGBA (0: not probed). */
    static volatile String offReason = "not decided";
    static volatile int probedFormat;
    /** The ImageData generateHwId is uploading when its entry fits stock's path; render thread only. */
    static Object current;
    private static Entry currentEntry;
    private static boolean currentLarge;
    /** Whether a level of {@link #current} already went up compressed (the mixed-format check). */
    private static boolean currentCompressed;
    private static boolean firstCompressedDone, smallChecked, mixedLogged;
    /** Start of the current generateHwId, for a texture span; render thread only. */
    private static long spanStartNs;
    private static int firstCompressedError;
    /** texImage2D calls (render thread): zero with uploads happening means the rewrite is not in the running class. */
    static int calls;

    public static final AtomicInteger encodedCount = new AtomicInteger(), droppedCount = new AtomicInteger(),
        compressedCount = new AtomicInteger(), fallbackPathCount = new AtomicInteger(), fallbackFormatCount = new AtomicInteger(),
        fallbackMismatchCount = new AtomicInteger(), fallbackNoEntryCount = new AtomicInteger();
    private static volatile boolean printed;

    public static final class Level {
        public final ByteBuffer rgba;
        public final int w;
        public final int h;
        public final ByteBuffer bc3;
        public Level(ByteBuffer rgba, int w, int h, ByteBuffer bc3) {
            this.rgba = rgba; this.w = w; this.h = h; this.bc3 = bc3;
        }
    }

    /**
     * One ImageData's blocks. mips: the levels are stock's mip chain (generateHwId's mip path); otherwise one level, ImageData.data
     * as the no-mip path uploads it. Used only when stock's own path decision at upload equals this one.
     */
    public record Entry(Level[] levels, boolean mips) {}

    /** Synchronized identity map: ImageData instance -> its encoded per-level BC3 blocks. */
    public static final Map<Object, Entry> encoded = Collections.synchronizedMap(new WeakHashMap<>());

    /** texCompressLarge: images encoded although the game would upload them as plain RGBA. */
    static final Map<Object, Boolean> large = Collections.synchronizedMap(new WeakHashMap<>());
    /** texCompressLarge: textures now compressed that way, with each level's {w, h}, so setData can make them RGBA again. */
    private static final Map<Object, int[][]> largeUploads = Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile boolean largeOn;
    /** texCompressBc7, decided with s3tc on the render thread, before any worker may encode. */
    static volatile boolean bc7On;

    private static java.lang.invoke.VarHandle dataH, assetFlagsH, idH;   // package-private / protected game fields
    private static volatile boolean uploadBound;
    /** texMipsGpu: the ImageData whose chain the card builds during this generateHwId, and the texture's GL name; render thread only. */
    static Object mipsCurrent;
    static int mipsTexture;

    /** The GL calls (tests replace them). */
    public interface Gl {
        void texImage2D(int target, int level, int internalformat, int w, int h, int border, int format, int type, ByteBuffer pixels);
        void compressedTexImage2D(int target, int level, int internalformat, int w, int h, int border, ByteBuffer pixels);
        int getError();
        /** The internal format the driver gives a 4x4 GL_COMPRESSED_RGBA texture (GL context current). */
        int probeCompressedFormat();
        // texCompressDiskCache's three; the defaults read nothing back
        default int getTexLevelParameteri(int target, int level, int name) { return 0; }
        /** The level's compressed bytes into out (position to limit). False when they cannot be read. */
        default boolean getCompressedTexImage(int target, int level, ByteBuffer out) { return false; }
        default String getString(int name) { return ""; }
    }
    static final Gl REAL_GL = new Gl() {
        public void texImage2D(int target, int level, int internalformat, int w, int h, int border, int format, int type, ByteBuffer pixels) {
            org.lwjgl.opengl.GL11.glTexImage2D(target, level, internalformat, w, h, border, format, type, pixels);
        }
        public void compressedTexImage2D(int target, int level, int internalformat, int w, int h, int border, ByteBuffer pixels) {
            org.lwjgl.opengl.GL13.glCompressedTexImage2D(target, level, internalformat, w, h, border, pixels);
        }
        public int getError() { return org.lwjgl.opengl.GL11.glGetError(); }
        @Override public int getTexLevelParameteri(int target, int level, int name) { return org.lwjgl.opengl.GL11.glGetTexLevelParameteri(target, level, name); }
        @Override public boolean getCompressedTexImage(int target, int level, ByteBuffer out) {
            // with a pack buffer bound the call would write into that buffer, taking the address as an offset
            if (org.lwjgl.opengl.GL11.glGetInteger(0x88ED) != 0) return false;   // GL_PIXEL_PACK_BUFFER_BINDING
            org.lwjgl.opengl.GL13.glGetCompressedTexImage(target, level, out);
            return true;
        }
        @Override public String getString(int name) { return String.valueOf(org.lwjgl.opengl.GL11.glGetString(name)); }
        public int probeCompressedFormat() {
            int prev = org.lwjgl.opengl.GL11.glGetInteger(0x8069);   // GL_TEXTURE_BINDING_2D
            int t = org.lwjgl.opengl.GL11.glGenTextures();
            try {
                org.lwjgl.opengl.GL11.glBindTexture(0x0DE1, t);
                org.lwjgl.opengl.GL11.glTexImage2D(0x0DE1, 0, 34030, 4, 4, 0, 6408, 5121, ByteBuffer.allocateDirect(64));
                return org.lwjgl.opengl.GL11.glGetTexLevelParameteri(0x0DE1, 0, 0x1003);   // GL_TEXTURE_INTERNAL_FORMAT
            } finally {
                org.lwjgl.opengl.GL11.glDeleteTextures(t);
                org.lwjgl.opengl.GL11.glBindTexture(0x0DE1, prev);
            }
        }
    };
    static volatile Gl gl = REAL_GL;
    /** texCompressGpu: the compute encoder is ready (render thread decides it with s3tc); uploads count in gpuUploads. */
    static volatile boolean gpuOn;
    static int gpuUploads;

    /** Premain (the transform's switch) and Main. Loads no game class. */
    static void preInit() { init(); }
    public static void init() {
        try { largeOn = Settings.flag("texCompressLarge"); } catch (Throwable t) { largeOn = false; }
        try { guard.on = Settings.enabled && Settings.flag("texCompress"); }
        catch (Throwable t) { guard.on = false; }
    }

    /** Policy + state: is a pack texture (flags bit 4) to be encoded? */
    public static boolean wouldCompressPack(int flags) {
        if (!guard.on || !s3tc || gpuOn || !FastTransform.active("texCompress")) return false;
        try { if (!zombie.core.textures.TextureID.useCompressionOption) return false; } catch (Throwable t) { return false; }
        return (flags & 4) != 0;
    }

    /** Policy + state: is a plain ImageData to be encoded? (its TextureID's flags are checked at upload) */
    public static boolean wouldCompressImage() {
        if (!guard.on || !s3tc || gpuOn || !FastTransform.active("texCompress")) return false;
        try { return zombie.core.textures.TextureID.useCompressionOption; } catch (Throwable t) { return false; }
    }

    /** texCompressLarge: the size, flag and name rules of PzvoYield.takes, whatever the game's compression bit says. */
    static boolean wouldCompressLarge(Object image, int flags, String name) {
        return largeOn && guard.on && s3tc && !gpuOn && FastTransform.active("texCompress") && image instanceof zombie.core.textures.ImageData d
            && PzvoYield.takes(d.getWidthHW(), d.getHeightHW(), flags, name);
    }

    private static void encodeLarge(Object image, boolean mips) {
        large.put(image, true);
        encode(image, mips);
    }

    /** OnExit of FileTask_LoadPackImage.call(): task carries pack flags; ret is the ImageData. */
    public static void onPackImageExit(Object task, Object ret) {
        if (TexDiskCache.isStub(ret)) return;   // texCompressSkipDecode's stand-in holds no pixels
        int flags = reflectFlags(task);
        String name = packName(task);
        if (yields(ret, flags, name)) return;
        if (wouldCompressPack(flags)) encode(ret, packMips(flags));
        else if (wouldCompressLarge(ret, flags, name)) encodeLarge(ret, packMips(flags));
    }

    /** The same exit, for texCompressDiskCache's driver store: only a pack page with the compression flag is uploaded compressed. */
    public static void onPackDecoded(Object task, Object ret) {
        if (TexDiskCache.isStub(ret)) return;
        int flags = reflectFlags(task);
        if ((flags & 4) != 0 && !yields(ret, flags, packName(task))) TexDiskCache.prepare(ret, packMips(flags));
    }

    /**
     * generateHwId's mip path is flags 64 and not 16 (and its argument, true for decoded data); call() ran initMipMaps for flags
     * 64 (@44-55), so those levels and the premultiplied base are final. Without 64 the base is raw and stays so on the no-mip path.
     */
    static boolean packMips(int flags) { return (flags & 64) != 0 && (flags & 16) == 0; }

    /** PZViewpointOptimizer will upload this image itself (PzvoYield). */
    public static boolean yields(Object image, int flags, String name) {
        return image instanceof zombie.core.textures.ImageData d && PzvoYield.yields(d.getWidthHW(), d.getHeightHW(), flags, name);
    }

    private static final class PackFields {
        static final java.lang.invoke.VarHandle FLAGS = Game.field(zombie.asset.FileTask_LoadPackImage.class, "flags", int.class);
        static final java.lang.invoke.VarHandle PACK = Game.field(zombie.asset.FileTask_LoadPackImage.class, "packName", String.class);
        static final java.lang.invoke.VarHandle IMAGE = Game.field(zombie.asset.FileTask_LoadPackImage.class, "imageName", String.class);
    }

    /** "pack/page" of a pack-image task: what the optimizer's name exclusions are matched against. */
    static String packName(Object task) { return text(task, "packName") + "/" + text(task, "imageName"); }

    /** The file name of an image task, or null. */
    public static String imageName(Object task) { return text(task, "imageName"); }

    private static final java.util.concurrent.ConcurrentHashMap<String, java.lang.reflect.Field> NAMES = new java.util.concurrent.ConcurrentHashMap<>();

    static String text(Object task, String field) {
        if (task == null) return null;
        if (task instanceof zombie.asset.FileTask_LoadPackImage) {
            java.lang.invoke.VarHandle h = "packName".equals(field) ? PackFields.PACK : "imageName".equals(field) ? PackFields.IMAGE : null;
            if (h != null) return (String) h.get(task);
        }
        try {
            java.lang.reflect.Field f = NAMES.get(task.getClass().getName() + "." + field);
            if (f == null) {
                f = task.getClass().getDeclaredField(field);
                f.setAccessible(true);
                NAMES.put(task.getClass().getName() + "." + field, f);
            }
            return (String) f.get(task);
        } catch (Throwable t) { return null; }
    }

    /** OnExit of FileTask_LoadImageData.call(): ret is the ImageData. */
    public static void onImageExit(Object ret, boolean mips) { onImageExit(ret, mips, null); }

    /** name: the file's name (texCompressLarge leaves some names alone). */
    public static void onImageExit(Object ret, boolean mips, String name) {
        if (!wouldCompressImage()) {
            if (wouldCompressLarge(ret, 0, name)) encodeLarge(ret, mips);
            return;
        }
        // mips: mipsOnLoader built the chain, so its levels are final. Else the raw base: the TextureID's flags are known only
        // at upload, where onGenerateEnter checks the path.
        encode(ret, mips);
    }

    static int reflectFlags(Object task) {
        if (!(task instanceof zombie.asset.FileTask_LoadPackImage)) return 0;
        java.lang.invoke.VarHandle h = PackFields.FLAGS;
        return h == null ? 0 : (int) h.get(task);
    }

    /**
     * Encodes what stock will upload, never changing the ImageData: getMipMapData generates and premultiplies on first use, so it
     * is called only where call() already did (mips). Pool thread.
     */
    private static final ThreadLocal<byte[][]> ENCODE_SCRATCH = ThreadLocal.withInitial(() -> new byte[2][0]);

    private static void encode(Object o, boolean mips) {
        if (!(o instanceof zombie.core.textures.ImageData imageData) || imageData.data == null || TexQuality.latched()) return;
        try {
            int count = mips ? imageData.getMipMapCount() : 1;
            if (count <= 0) return;
            zombie.core.textures.MipMapLevel[] mLevels = new zombie.core.textures.MipMapLevel[count];
            int totalEncoded = 0;
            for (int i = 0; i < count; i++) {
                zombie.core.textures.MipMapLevel lvl = mips ? imageData.getMipMapData(i) : imageData.data;
                mLevels[i] = lvl;
                totalEncoded += Bc3.encodedSize(lvl.width, lvl.height);
            }
            ByteBuffer slab = ByteBuffer.allocateDirect(totalEncoded).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            Level[] levels = new Level[count];
            byte[][] sc = ENCODE_SCRATCH.get();
            byte[] src = sc[0], dst = sc[1];
            int slabOff = 0;
            for (int i = 0; i < count; i++) {
                zombie.core.textures.MipMapLevel lvl = mLevels[i];
                int w = lvl.width, h = lvl.height, n = w * h * 4;
                ByteBuffer rgba = lvl.getBuffer();
                ByteBuffer dup = rgba.duplicate();
                dup.rewind();
                if (dup.remaining() < n) throw new IllegalStateException("level " + i + " buffer short");
                if (src.length < n) { src = new byte[n]; if (n <= (16 << 20)) sc[0] = src; }
                dup.get(src, 0, n);
                int size = Bc3.encodedSize(w, h);
                if (dst.length < size) { dst = new byte[size]; if (size <= (4 << 20)) sc[1] = dst; }
                ByteBuffer bc3 = slab.slice(slabOff, size).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                slabOff += size;
                TexDiskCache.Key key = null;
                ByteBuffer cached = null;
                boolean seven = bc7On;
                if (TexDiskCache.guard.on && !seven) {
                    key = TexDiskCache.Key.of(ByteBuffer.wrap(src, 0, n), w, h, i);
                    cached = TexDiskCache.bc3.lookup(key);
                    if (cached != null && cached.remaining() != size) cached = null;
                    (cached != null ? TexDiskCache.bc3Hits : TexDiskCache.bc3Misses).incrementAndGet();
                }
                if (cached != null) {
                    bc3.put(cached).flip();
                } else {
                    if (seven) Bc7.encodeTo(src, w, h, dst);
                    else Bc3.encodeTo(src, w, h, dst);
                    bc3.put(dst, 0, size).flip();
                    if (key != null) TexDiskCache.bc3.put(key, BC3_FORMAT, bc3);
                }
                if (i == 0 && !seven && TexQuality.guard.on) {
                    if (cached != null) bc3.duplicate().get(dst, 0, size);
                    if (!TexQuality.accept(src, dst, w, h)) return;
                }
                levels[i] = new Level(rgba, w, h, bc3);
            }
            encoded.put(imageData, new Entry(levels, mips));
            encodedCount.incrementAndGet();
        } catch (Throwable t) {
            guard.fail(t);
            encoded.remove(o);
        }
    }

    private static synchronized boolean bindUpload() {
        if (!uploadBound) {
            uploadBound = true;
            dataH = Game.field(zombie.core.textures.TextureID.class, "data", zombie.core.textures.ImageData.class);
            assetFlagsH = Game.field(zombie.core.textures.TextureID.TextureIDAssetParams.class, "flags", int.class);
            idH = Game.field(zombie.core.textures.TextureID.class, "id", int.class);
        }
        return dataH != null && assetFlagsH != null && idH != null;
    }

    /**
     * OnEnter of TextureID.generateHwId(Z) (render thread). Sets {@link #current} only when the data's entry assumed the path stock
     * takes now: flags = assetParams.flags, or useCompressionOption ? 4 : 0 without params (37-65); mips = 64 && !16 && arg (105-126).
     */
    public static void onGenerateEnter(Object textureId, boolean arg) {
        if (Spans.guard.on) spanStartNs = System.nanoTime();
        current = null;
        currentEntry = null;
        currentLarge = false;
        currentCompressed = false;
        mipsCurrent = null;
        mipsTexture = 0;
        if (GpuMips.on() && GpuMips.any() && textureId instanceof zombie.core.textures.TextureID tid && bindUpload()) try {
            Object data = dataH.get(tid);
            if (data != null && GpuMips.takes(data)) {
                mipsCurrent = data;
                mipsTexture = (int) idH.get(tid);
            }
        } catch (Throwable t) { mipsCurrent = null; guard.fail(t); }
        if (!s3tcKnown) {
            s3tcKnown = true;
            boolean caps = false;
            String capsErr = null;
            if (guard.on) {
                try {
                    var c = org.lwjglx.opengl.Display.capabilities;
                    caps = c.GL_ARB_texture_compression && c.GL_EXT_texture_compression_s3tc;   // stock needs the first for 34030
                } catch (Throwable t) { capsErr = String.valueOf(t); }
            }
            s3tc = decideReady(caps);
            if (s3tc && Settings.flag("texCompressBc7")) {
                try { bc7On = org.lwjglx.opengl.Display.capabilities.GL_ARB_texture_compression_bptc; }
                catch (Throwable t) { bc7On = false; }
                Log.say("texCompressBc7 " + (bc7On ? "on (the graphics-card encoder stays off: it makes BC3)" : "off: no BPTC; BC3 as usual"));
            }
            if (s3tc && !bc7On && Settings.flag("texCompressGpu")) gpuOn = GpuBc3.init();
            if (capsErr != null && offReason.equals("no S3TC")) offReason = capsErr;
        }
        if (!guard.on || !s3tc || encoded.isEmpty() || !(textureId instanceof zombie.core.textures.TextureID tid) || !bindUpload()) return;
        Object data = dataH.get(tid);
        Entry e = data == null ? null : encoded.get(data);
        if (e == null) return;
        var ap = tid.assetParams;
        int flags = ap != null ? (int) assetFlagsH.get(ap) : (zombie.core.textures.TextureID.useCompressionOption ? 4 : 0);
        boolean mips = (flags & 64) != 0 && (flags & 16) == 0 && arg;
        if (e.mips() != mips || (mips && e.levels().length != ((zombie.core.textures.ImageData) data).getMipMapCount())) {
            encoded.remove(data);
            fallbackPathCount.incrementAndGet();
            return;
        }
        current = data;
        currentEntry = e;
        currentLarge = large.containsKey(data);
        currentTexture = currentLarge ? textureId : null;
    }

    /**
     * Once, render thread, GL context current. On only when the blocks replace work the driver would do: the rewrite is in, the GPU
     * has S3TC, and the driver stores GL_COMPRESSED_RGBA as S3TC itself (a driver may keep it uncompressed, and glGetError
     * cannot tell). The probe is one 4x4 texture; the binding is restored.
     */
    static boolean decideReady(boolean caps) {
        try {
            if (!guard.on) { offReason = "key off"; return false; }
            if (!FastTransform.active("texCompress")) { offReason = "rewrite off"; return false; }
            if (!caps) { offReason = "no S3TC"; return false; }
            drainErrors();
            probedFormat = gl.probeCompressedFormat();
            drainErrors();
            if (probedFormat != 0x83F3 && probedFormat != 0x83F2) {   // DXT5, DXT3
                offReason = "the driver keeps GL_COMPRESSED_RGBA as 0x" + Integer.toHexString(probedFormat);
                return false;
            }
            return true;
        } catch (Throwable t) {
            offReason = String.valueOf(t);
            return false;
        }
    }

    private static void drainErrors() { for (int k = 0; k < 8 && gl.getError() != 0; k++) { } }

    /** OnExit of generateHwId (also on a throw). */
    public static void onGenerateExit() {
        long start = spanStartNs;
        spanStartNs = 0;
        if (start != 0) Spans.addOff(Spans.TEXTURE, start, System.nanoTime());
        Object tid = currentTexture, data = current;
        Entry ce = currentEntry;
        Object mipsData = mipsCurrent;
        mipsCurrent = null;
        mipsTexture = 0;
        if (mipsData != null) GpuMips.forget(mipsData);   // its chain is on the card; no level-0 upload will come again
        if (tid != null && currentCompressed && data != null) {
            Entry e = ce != null ? ce : encoded.get(data);
            if (e != null) {
                Level[] ls = e.levels();
                int[][] dims = new int[ls.length][];
                for (int i = 0; i < ls.length; i++) dims[i] = new int[] {ls[i].w, ls[i].h};
                largeUploads.put(tid, dims);
            }
        }
        currentTexture = null;
        current = null;
        currentEntry = null;
        currentLarge = false;
        currentCompressed = false;
    }

    private static Object currentTexture;

    /**
     * OnEnter of TextureID.setData (render thread): it writes RGBA into the existing texture, so one that texCompressLarge
     * compressed gets plain RGBA storage first. True when the smaller levels must be rebuilt afterwards.
     */
    public static boolean onSetData(Object textureId) {
        int[][] sizes = largeUploads.remove(textureId);
        if (sizes == null || !(textureId instanceof zombie.core.textures.TextureID tid)) return false;
        tid.bind();
        for (int i = 0; i < sizes.length; i++) gl.texImage2D(0x0DE1, i, 6408, sizes[i][0], sizes[i][1], 0, 6408, 5121, null);
        return sizes.length > 1;
    }

    public static void afterSetData(boolean rebuild) {
        if (rebuild) org.lwjgl.opengl.GL30.glGenerateMipmap(0x0DE1);
    }

    /**
     * Stands in for generateHwId's GL11.glTexImage2D calls (TexTransform). Compressed only for the current entry's level with the
     * same buffer object and size, as GL_COMPRESSED_RGBA from RGBA8; everything else is the stock call with the same arguments.
     */
    public static void texImage2D(int target, int level, int internalFormat, int w, int h, int border, int format, int type, ByteBuffer pixels) {
        boolean stock = true;
        calls++;
        if (mipsCurrent != null && level > 0) return;   // the stub levels generateHwId wants to upload are already built on the card
        try {
            Object cur = current;
            if (cur != null) {
                Entry ce = currentEntry;
                boolean isLarge = ce != null ? currentLarge : large.containsKey(cur);
                if (internalFormat != 34030 && !(internalFormat == 6408 && isLarge) || format != 6408 || type != 5121) fallbackFormatCount.incrementAndGet();
                else {
                    Entry e = ce != null ? ce : encoded.get(cur);
                    if (e == null) fallbackNoEntryCount.incrementAndGet();
                    else {
                        Level L = null;
                        if (pixels != null) {
                            Level[] arr = e.levels();
                            if (arr != null && level >= 0 && level < arr.length) {
                                Level cand = arr[level];
                                if (cand != null && cand.rgba == pixels && cand.w == w && cand.h == h) L = cand;
                            }
                        }
                        if (L == null) {
                            fallbackMismatchCount.incrementAndGet();
                            if (currentCompressed && !mixedLogged) { mixedLogged = true; Log.say("texCompress: level " + level + " fell back after a compressed level (mixed formats in one texture)"); }
                        } else {
                            boolean small = w < 4 || h < 4, check = !firstCompressedDone || (small && !smallChecked);
                            if (check) drainErrors();
                            gl.compressedTexImage2D(target, level, bc7On ? Bc7.GL_FORMAT : 0x83F3, w, h, border, L.bc3);
                            stock = false;
                            if (check) {
                                int err = gl.getError();
                                if (!firstCompressedDone || err != 0) firstCompressedError = err;
                                firstCompressedDone = true;
                                if (small) smallChecked = true;
                                if (err != 0) {
                                    Log.say("texCompress off: glCompressedTexImage2D (" + w + "x" + h + ") gave GL error 0x" + Integer.toHexString(err));
                                    guard.on = false;
                                    current = null;
                                    currentEntry = null;
                                    stock = true;
                                }
                            }
                            if (!stock) {
                                compressedCount.incrementAndGet();
                                currentCompressed = true;
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            guard.fail(t);
        }
        if (stock && gpuOn && current == null && pixels != null && internalFormat == 34030 && format == 6408 && type == 5121) try {
            boolean first = gpuUploads == 0;
            if (first) drainErrors();
            boolean ok = GpuBc3.upload(target, level, w, h, border, pixels, Settings.flag("devTexCompressGpuCheck"));
            if (ok && first) {
                int err = gl.getError();
                if (err != 0) { Log.say("texCompressGpu off: glCompressedTexImage2D from the buffer gave GL error 0x" + Integer.toHexString(err)); gpuOn = false; ok = false; }
            }
            if (ok) { gpuUploads++; stock = false; }
            if (!GpuBc3.ready) gpuOn = false;
        } catch (Throwable t) { gpuOn = false; guard.fail(t); }
        if (stock && mipsCurrent != null && level == 0 && pixels != null && internalFormat == 6408 && format == 6408 && type == 5121) try {
            TexDiskCache.upload(gl, target, level, internalFormat, w, h, border, format, type, pixels);   // level 0 goes up the usual way
            zombie.core.textures.ImageData d = (zombie.core.textures.ImageData) mipsCurrent;
            if (GpuMips.build(d, mipsTexture, d.getMipMapCount(), w, h, Settings.flag("devTexMipsGpuCheck"))) stock = false;
            else mipsCurrent = null;   // the card could not build: the stock level calls run (the stubs hold zeros)
        } catch (Throwable t) { mipsCurrent = null; guard.fail(t); }
        else if (stock && mipsCurrent != null && level == 0) mipsCurrent = null;   // no-data or odd-format path: stock rules
        if (stock) TexDiskCache.upload(gl, target, level, internalFormat, w, h, border, format, type, pixels);
    }

    /** OnEnter of ImageData.dispose(): drop the entry (and its BC3 buffers). */
    public static void onDispose(Object imageData) {
        if (imageData == null) return;
        if (encoded.remove(imageData) != null) droppedCount.incrementAndGet();
    }

    /** Lookup a stored level; identity + size match only. */
    public static Level levelFor(Object imageData, int level, ByteBuffer rgba, int w, int h) {
        Entry e = encoded.get(imageData);
        Level[] arr = e == null ? null : e.levels();
        if (arr == null || level < 0 || level >= arr.length) return null;
        Level L = arr[level];
        if (L == null) return null;
        if (L.rgba != rgba) return null;
        if (L.w != w || L.h != h) return null;
        return L;
    }

    /** GameLoadingState exit: the counts so far. */
    public static void printSummaryOnce() {
        if (printed || !(guard.on || encodedCount.get() > 0)) return;
        printed = true;
        String err = !firstCompressedDone ? "n/a" : firstCompressedError == 0 ? "clean" : "0x" + Integer.toHexString(firstCompressedError);
        Log.say("texCompress: " + encodedCount.get() + " encoded, " + compressedCount.get() + " compressed uploads, fallbacks: path "
            + fallbackPathCount.get() + ", format " + fallbackFormatCount.get() + ", mismatch " + fallbackMismatchCount.get() + ", no entry "
            + fallbackNoEntryCount.get() + "; glGetError " + err + (s3tc ? "" : "; off: " + offReason)
            + (probedFormat != 0 ? "; driver format 0x" + Integer.toHexString(probedFormat) : "") + "; " + calls + " texImage2D calls, rewrite "
            + (FastTransform.active("texCompress") ? "on" : "off: " + FastTransform.reason("texCompress"))
            + (gpuUploads > 0 ? "; " + gpuUploads + " levels encoded on the GPU" : ""));
    }

    static void resetForTest() {
        guard.on = false;
        s3tc = false;
        s3tcKnown = true;   // tests have no GL context; they set s3tc themselves
        current = null;
        currentEntry = null;
        currentLarge = false;
        currentCompressed = firstCompressedDone = smallChecked = mixedLogged = printed = false;
        offReason = "not decided";
        probedFormat = 0;
        FastTransform.setForTest("texCompress", true, "");   // tests run without the class rewrite; the gate's own test sets it false
        firstCompressedError = 0;
        calls = 0;
        encoded.clear();
        for (AtomicInteger c : new AtomicInteger[] { encodedCount, droppedCount, compressedCount, fallbackPathCount,
                fallbackFormatCount, fallbackMismatchCount, fallbackNoEntryCount }) c.set(0);
        gl = REAL_GL;
        gpuOn = false;
        gpuUploads = 0;
        mipsCurrent = null;
        mipsTexture = 0;
        GpuBc3.reset();
        GpuMips.reset();
    }
}
