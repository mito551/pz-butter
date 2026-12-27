package pzbutter;

import java.lang.invoke.VarHandle;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntUnaryOperator;

import zombie.core.textures.ImageData;

// TODO: Variant rounds (V-009)
/**
 * mipsOnLoader (Plan 35 Task 6): a plain image is decoded on a file worker, but its mipmaps and premultiplied alpha are made
 * later in TextureID.generateHwId, on the render or main thread, by the first ImageData.getMipMapData. When the texture will
 * take that mip path, this makes the same call on the worker, right after decoding: same method and input, so the same bytes.
 *
 * Left to the game: anything not on the mip path, a texture over its size limit (limitMaxSize sets preserveTransparentColor
 * before it builds the chain, so building first would give other bytes), animated images, and loads whose flags are unknown.
 * After onImageExit returns true every mip level of that ImageData is final.
 */
public final class LoaderMips {
    private LoaderMips() {}

    public static final Guard guard = Guard.auto("mipsOnLoader");

    private static final int CONFLICT = -1, LIMIT_FLAGS = 384;

    /** The flags of the loads waiting for one path; CONFLICT when they differ, until every one of them has been taken. */
    private record Pending(int flags, int loads) {}

    // ponytail: a load that never runs leaves its entry behind; the map is cleared past 4096 entries.
    private static final ConcurrentHashMap<String, Pending> pending = new ConcurrentHashMap<>();
    private static final AtomicLong built = new AtomicLong(), notMipPath = new AtomicLong(), oversize = new AtomicLong(), noFlags = new AtomicLong();

    /** Core.getMaxTextureSizeFromFlags, what limitMaxSize compares both sides with (tests replace it). */
    static volatile IntUnaryOperator maxSize = flags -> zombie.core.Core.getInstance().getMaxTextureSizeFromFlags(flags);

    private static final class Fields {
        static final VarHandle PARAMS = need(zombie.core.textures.TextureID.class, "assetParams", zombie.core.textures.TextureID.TextureIDAssetParams.class);
        static final VarHandle FLAGS = need(zombie.core.textures.TextureID.TextureIDAssetParams.class, "flags", int.class);
        static final VarHandle SUB = need(zombie.core.textures.TextureID.TextureIDAssetParams.class, "subTexture", zombie.fileSystem.FileSystem.SubTexture.class);
        static final VarHandle NAME = need(zombie.asset.FileTask_LoadImageData.class, "imageName", String.class);
        static final VarHandle FRAMES = need(ImageData.class, "frames", java.util.ArrayList.class);

        private static VarHandle need(Class<?> owner, String name, Class<?> type) {
            VarHandle h = Game.field(owner, name, type);
            if (h == null) throw new IllegalStateException("no " + owner.getName() + "." + name);
            return h;
        }
    }

    /** generateHwId makes mips for flags 64 and not 16; 512 is the depth upload. */
    static boolean mipPath(int flags) {
        return (flags & 64) != 0 && (flags & (16 | 512)) == 0;
    }

    /** OnEnter of TextureIDAssetManager.startLoading: before the load task exists. A pack texture (subTexture) loads elsewhere. */
    @Guarded(value = "guard", check = true)
    public static void onStartLoading(Object asset) {
        if (!(asset instanceof zombie.core.textures.TextureID texture)) return;
        Object params = Fields.PARAMS.get(texture);
        if (params == null || Fields.SUB.get(params) != null) return;
        remember(texture.getPath().getPath(), (int) Fields.FLAGS.get(params));
    }

    static void remember(String path, int flags) {
        if (!guard.on) return;
        if (pending.size() > 4096) pending.clear();
        pending.merge(path, new Pending(flags, 1), (old, one) -> new Pending(old.flags == flags ? flags : CONFLICT, old.loads + 1));
    }

    private static Integer take(String path) {
        Pending[] had = {null};
        pending.computeIfPresent(path, (k, p) -> {
            had[0] = p;
            return p.loads == 1 ? null : new Pending(p.flags, p.loads - 1);
        });
        return had[0] == null || had[0].flags == CONFLICT ? null : had[0].flags;
    }

    /** OnExit of FileTask_LoadImageData.call(): task is the call's own object, imageData its result (null when it threw). */
    @Guarded(value = "guard", orElse = "false", check = true)
    public static boolean onImageExit(Object task, Object imageData) {
        String name = (String) Fields.NAME.get((zombie.asset.FileTask_LoadImageData) task);
        Integer flags = take(name);
        if (!(imageData instanceof ImageData image) || image.data == null) return false;
        if (flags == null) {
            noFlags.incrementAndGet();
            return false;
        }
        java.util.ArrayList<?> frames = (java.util.ArrayList<?>) Fields.FRAMES.get(image);
        if (frames != null && !frames.isEmpty()) {
            notMipPath.incrementAndGet();
            return false;
        }
        if ((flags & LIMIT_FLAGS) != 0) {   // before the mip question: the game limits the size whether the texture gets mips or not (C-511)
            int max = maxSize.applyAsInt(flags);
            if (image.getWidth() > max || image.getHeight() > max) {
                oversize.incrementAndGet();
                shrinkFlags.set(flags);   // C-298: LoaderMips.shrinkLate, the next loader step, builds TextureID.limitMaxSize's result
                return false;
            }
        }
        if (!mipPath(flags)) {
            notMipPath.incrementAndGet();
            return false;
        }
        if (GpuMips.takesOver(image, flags, name)) {   // texMipsGpu: the graphics card makes the chain at the level-0 upload
            built.incrementAndGet();
            return true;
        }
        image.getMipMapData(0);   // the call generateHwId makes
        built.incrementAndGet();
        return true;
    }

    private static final ThreadLocal<Integer> shrinkFlags = new ThreadLocal<>();
    private static final AtomicLong shrunk = new AtomicLong();

    /**
     * C-298: the loader step of an oversize image, before texCompress and its disk cache look at it (C-511: after them their blocks
     * were made for the large image, which the game then threw away). Builds what TextureID.limitMaxSize builds on the game thread (same
     * steps, bytes and flags, read from the bytecode): the first level that fits the limit, copied into a new ImageData with
     * alphaPaddingDone, the old one disposed. The game's own limitMaxSize then finds it small enough and leaves it alone.
     * Returns the new image, or null when there is nothing to replace.
     */
    @Guarded(value = "guard", orElse = "null", check = true)
    public static Object shrinkLate(Object image) {
        Integer flags = shrinkFlags.get();
        if (flags == null) return null;
        shrinkFlags.remove();
        if (!(image instanceof ImageData src) || src.data == null) return null;
        if (TexCompress.encoded.containsKey(src) || TexDiskCache.tracked(src)) return null;   // their state is keyed on this image and its buffers
        int max = maxSize.applyAsInt(flags);
        if (src.getWidth() <= max && src.getHeight() <= max) return null;
        src.preserveTransparentColor = true;
        zombie.core.textures.MipMapLevel level = src.getData();
        int i = 0;
        while (level.width > max || level.height > max) level = src.getMipMapData(++i);
        zombie.core.utils.WrappedBuffer buf = zombie.core.utils.DirectBufferAllocator.allocate(level.getBuffer().capacity());
        level.getBuffer().rewind();
        buf.getBuffer().put(level.getBuffer());
        buf.getBuffer().rewind();
        ImageData out = new ImageData(src.getWidth() >> i, src.getHeight() >> i, buf);
        out.alphaPaddingDone = true;
        src.dispose();
        shrunk.incrementAndGet();
        return out;
    }

    static String stats() {
        return "mipsOnLoader: built " + built.get() + ", not mip path " + notMipPath.get() + ", oversize " + oversize.get() + ", no flags " + noFlags.get() + ", shrunk on loader " + shrunk.get();
    }

    /** At world exit: the applied line, once a load was looked at. */
    static void report() {
        if (built.get() + notMipPath.get() + oversize.get() + noFlags.get() > 0) Log.say(stats());
        if (MipArrays.LEVELS.sum() > 0) Log.say(MipArrays.stats());
    }

    static void resetForTest() {
        pending.clear();
        shrinkFlags.remove();
    }
}
