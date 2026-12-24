package pzbutter;

import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;

import sun.misc.Unsafe;

/**
 * meshBufferFree (Plan 35 Task 5): Jassimp makes one direct buffer per mesh channel and three per animation channel, and the
 * game's loaders copy them into their own arrays before JAssImpImporter.takeOutTheTrash, which only clears lists. The buffers
 * then wait for the garbage collector. This frees them there, on the loader thread.
 *
 * Safety (full reader list in the Plan 35 ledger): in 42.22 every reader of these fields runs before takeOutTheTrash, which is
 * the last call before each loader returns, and what the loaders return holds no Jassimp buffer. Each field is set to null
 * before its memory goes, so a late reader gets null. A freed buffer that something else still held would crash the JVM,
 * which no guard catches.
 */
public final class MeshFree {
    private MeshFree() {}

    public static final Guard guard = Guard.auto("meshBufferFree");

    static final String[] MESH_FIELDS = {"m_vertices", "m_faces", "m_faceOffsets", "m_normals", "m_tangents", "m_bitangents"};
    static final String[] MESH_ARRAYS = {"m_colorsets", "m_texcoords"};
    static final String[] CHANNEL_FIELDS = {"m_posKeys", "m_rotKeys", "m_scaleKeys"};

    private static final AtomicLong freed = new AtomicLong(), freedBytes = new AtomicLong(), refused = new AtomicLong();

    private static final class Cleaner {
        static final Unsafe UNSAFE = unsafe();

        private static Unsafe unsafe() {
            try {
                var f = Unsafe.class.getDeclaredField("theUnsafe");
                f.setAccessible(true);
                return (Unsafe) f.get(null);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static final class Fields {
        static final VarHandle[] MESH = handles(jassimp.AiMesh.class, MESH_FIELDS, ByteBuffer.class);
        static final VarHandle[] ARRAYS = handles(jassimp.AiMesh.class, MESH_ARRAYS, ByteBuffer[].class);
        static final VarHandle[] CHANNEL = handles(jassimp.AiNodeAnim.class, CHANNEL_FIELDS, ByteBuffer.class);

        private static VarHandle[] handles(Class<?> owner, String[] names, Class<?> type) {
            VarHandle[] out = new VarHandle[names.length];
            for (int i = 0; i < names.length; i++) {
                out[i] = Game.field(owner, names[i], type);
                if (out[i] == null) throw new IllegalStateException("no " + owner.getName() + "." + names[i]);   // a changed class: free nothing
            }
            return out;
        }
    }

    /** True when the buffer was freed. Only a direct buffer that owns its memory is: invokeCleaner refuses a slice or duplicate. */
    private static boolean release(ByteBuffer b) {
        int size = b.capacity();
        try {
            Cleaner.UNSAFE.invokeCleaner(b);
        } catch (IllegalArgumentException e) {
            return false;
        }
        freed.incrementAndGet();
        freedBytes.addAndGet(size);
        return true;
    }

    /** Sets the field to null, then frees the buffer it held. A buffer that cannot be freed is put back. */
    static boolean free(Object owner, VarHandle field) {
        ByteBuffer b = (ByteBuffer) field.get(owner);
        if (b == null || !b.isDirect()) return false;
        field.set(owner, (ByteBuffer) null);
        if (release(b)) return true;
        field.set(owner, b);
        refused.incrementAndGet();
        return false;
    }

    static void freeAll(ByteBuffer[] buffers) {
        if (buffers == null) return;
        for (int i = 0; i < buffers.length; i++) {
            ByteBuffer b = buffers[i];
            if (b == null || !b.isDirect()) continue;
            buffers[i] = null;
            if (!release(b)) {
                buffers[i] = b;
                refused.incrementAndGet();
            }
        }
    }

    /** At the start of takeOutTheTrash, before it clears the lists this walks. */
    public static void onTrash(Object aiScene) {
        if (!guard.on || aiScene == null) return;
        try {
            jassimp.AiScene scene = (jassimp.AiScene) aiScene;
            for (jassimp.AiMesh mesh : scene.getMeshes()) {
                for (VarHandle f : Fields.MESH) free(mesh, f);
                for (VarHandle f : Fields.ARRAYS) freeAll((ByteBuffer[]) f.get(mesh));
            }
            for (jassimp.AiAnimation animation : scene.getAnimations())
                for (jassimp.AiNodeAnim channel : animation.getChannels())
                    for (VarHandle f : Fields.CHANNEL) free(channel, f);
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    static String stats() {
        return "meshBufferFree: freed " + freed.get() + " buffers, " + Fmt.f1(freedBytes.get() / 1048576.0) + " MB, refused " + refused.get();
    }

    /** At world exit: the applied line, once something was freed or refused. */
    static void report() {
        if (freed.get() + refused.get() > 0) Log.say(stats());
    }
}
