package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;

/** meshBufferFree (Plan 35 Task 5). The walk over a real scene runs on game objects whose buffers are set by hand. */
final class MeshFreeTest {
    static final class Holder { ByteBuffer buf; Holder(ByteBuffer b) { buf = b; } }

    private static final VarHandle BUF;
    static {
        try { BUF = MethodHandles.lookup().findVarHandle(Holder.class, "buf", ByteBuffer.class); }
        catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    static void run() throws Exception {
        MeshFree.guard.arm();
        boolean was = MeshFree.guard.on;
        MeshFree.guard.on = true;
        try {
            freeNullsFieldFirst();
            freeRefusesSlice();
            freeRefusesHeap();
            freeNullField();
            freeTwiceSafe();
            arrayElements();
            onTrashNull();
            onTrashWalksScene();
            offLeavesScene();
        } finally {
            MeshFree.guard.on = was;
        }
    }

    private static BufferPoolMXBean direct() {
        return ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream().filter(p -> p.getName().equals("direct")).findFirst().orElseThrow();
    }

    static void freeNullsFieldFirst() {
        Holder h = new Holder(ByteBuffer.allocateDirect(32 << 20));
        long before = direct().getMemoryUsed();
        assert MeshFree.free(h, BUF);
        assert h.buf == null;
        assert direct().getMemoryUsed() <= before - (31L << 20) : "native memory is released at once, not at the next GC";
    }

    static void freeRefusesSlice() {
        ByteBuffer whole = ByteBuffer.allocateDirect(64), slice = whole.slice(8, 16);
        Holder h = new Holder(slice);
        String before = MeshFree.stats();
        assert !MeshFree.free(h, BUF);
        assert h.buf == slice : "a slice stays set";
        assert !MeshFree.stats().equals(before) : "counted as refused";
        whole.put(0, (byte) 7);
        assert whole.get(0) == 7;
    }

    static void freeRefusesHeap() {
        ByteBuffer heap = ByteBuffer.allocate(16);
        Holder h = new Holder(heap);
        assert !MeshFree.free(h, BUF) && h.buf == heap;
    }

    static void freeNullField() {
        assert !MeshFree.free(new Holder(null), BUF);
    }

    static void freeTwiceSafe() {
        Holder h = new Holder(ByteBuffer.allocateDirect(64));
        assert MeshFree.free(h, BUF) && !MeshFree.free(h, BUF);
    }

    static void arrayElements() {
        ByteBuffer heap = ByteBuffer.allocate(4);
        ByteBuffer[] sets = {ByteBuffer.allocateDirect(64), null, heap};
        MeshFree.freeAll(sets);
        assert sets[0] == null && sets[1] == null && sets[2] == heap;
        MeshFree.freeAll(null);
    }

    static void onTrashNull() {
        MeshFree.onTrash(null);
    }

    private static Object make(Class<?> type) throws Exception {
        var c = type.getDeclaredConstructor();
        c.setAccessible(true);
        return c.newInstance();
    }

    private static java.lang.reflect.Field field(Class<?> type, String name) throws Exception {
        var f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static Object[] scene() throws Exception {
        Object scene = make(jassimp.AiScene.class), mesh = make(jassimp.AiMesh.class);
        var animCtor = jassimp.AiAnimation.class.getDeclaredConstructor(String.class, double.class, double.class);
        animCtor.setAccessible(true);
        Object anim = animCtor.newInstance("a", 1d, 1d);
        var channelCtor = jassimp.AiNodeAnim.class.getDeclaredConstructors()[0];
        channelCtor.setAccessible(true);
        Object[] args = new Object[channelCtor.getParameterCount()];
        for (int i = 0; i < args.length; i++) {
            Class<?> t = channelCtor.getParameterTypes()[i];
            args[i] = t == int.class ? 1 : t == String.class ? "bone" : null;
        }
        Object channel = channelCtor.newInstance(args);
        @SuppressWarnings("unchecked") var meshes = (java.util.List<Object>) field(jassimp.AiScene.class, "m_meshes").get(scene);
        meshes.add(mesh);
        @SuppressWarnings("unchecked") var anims = (java.util.List<Object>) field(jassimp.AiScene.class, "m_animations").get(scene);
        anims.add(anim);
        @SuppressWarnings("unchecked") var channels = (java.util.List<Object>) field(jassimp.AiAnimation.class, "m_nodeAnims").get(anim);
        channels.add(channel);
        for (String n : MeshFree.MESH_FIELDS) field(jassimp.AiMesh.class, n).set(mesh, ByteBuffer.allocateDirect(64));
        for (String n : MeshFree.MESH_ARRAYS) java.lang.reflect.Array.set(field(jassimp.AiMesh.class, n).get(mesh), 0, ByteBuffer.allocateDirect(64));
        for (String n : MeshFree.CHANNEL_FIELDS) field(jassimp.AiNodeAnim.class, n).set(channel, ByteBuffer.allocateDirect(64));
        return new Object[] {scene, mesh, channel};
    }

    /** Every ByteBuffer field of the two game classes is on the free list, and the walk empties each. */
    static void onTrashWalksScene() throws Exception {
        java.util.Set<String> listed = new java.util.HashSet<>(java.util.List.of(MeshFree.MESH_FIELDS));
        listed.addAll(java.util.List.of(MeshFree.MESH_ARRAYS));
        listed.addAll(java.util.List.of(MeshFree.CHANNEL_FIELDS));
        for (Class<?> c : new Class<?>[] {jassimp.AiMesh.class, jassimp.AiNodeAnim.class})
            for (var f : c.getDeclaredFields())
                if (f.getType() == ByteBuffer.class || f.getType() == ByteBuffer[].class) assert listed.contains(f.getName()) : "not listed: " + f;
        Object[] s = scene();
        MeshFree.onTrash(s[0]);
        assert MeshFree.guard.on : "walk failed";
        for (String n : MeshFree.MESH_FIELDS) assert field(jassimp.AiMesh.class, n).get(s[1]) == null : n;
        for (String n : MeshFree.MESH_ARRAYS) assert java.lang.reflect.Array.get(field(jassimp.AiMesh.class, n).get(s[1]), 0) == null : n;
        for (String n : MeshFree.CHANNEL_FIELDS) assert field(jassimp.AiNodeAnim.class, n).get(s[2]) == null : n;
    }

    static void offLeavesScene() throws Exception {
        Object[] s = scene();
        MeshFree.guard.on = false;
        try {
            MeshFree.onTrash(s[0]);
            assert field(jassimp.AiMesh.class, "m_vertices").get(s[1]) != null;
        } finally {
            MeshFree.guard.on = true;
        }
    }
}
