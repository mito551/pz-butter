package pzbutter;

import java.nio.IntBuffer;
import java.util.HashSet;
import java.util.Set;

/** Unit tests for BindlessMdi: capability gating, bindless handle residency lifecycle, indirect command & quad packing. */
final class BindlessMdiTest {
    private BindlessMdiTest() {}

    static void run() {
        // Capability gating
        assert BindlessMdi.supports(true, true, true);
        assert !BindlessMdi.supports(false, true, true);
        assert !BindlessMdi.supports(true, false, true);
        assert !BindlessMdi.supports(true, true, false);

        // Handle table lifecycle (dedupe, residency, non-resident cleanup)
        Set<Long> resident = new HashSet<>();
        int[] queries = {0};
        BindlessMdi.HandleTable table = new BindlessMdi.HandleTable(new BindlessMdi.HandleOps() {
            @Override public long getHandle(int texId) { queries[0]++; return 0x1000_0000_0000L + texId; }
            @Override public void makeResident(long handle) { resident.add(handle); }
            @Override public void makeNonResident(long handle) { resident.remove(handle); }
        });
        long h1 = table.resolve(42);
        long h2 = table.resolve(42);
        assert h1 == h2 && queries[0] == 1 && resident.contains(h1) && table.size() == 1;
        table.release(42);
        assert !resident.contains(h1) && table.size() == 0;
        table.resolve(7);
        table.resolve(8);
        assert resident.size() == 2;
        table.clear();
        assert resident.isEmpty() && table.size() == 0;

        // Indirect command buffer packing
        BindlessMdi.CommandBatch batch = new BindlessMdi.CommandBatch();
        batch.add(60, 1, 0, 0, 0);
        batch.add(120, 1, 60, 40, 1);
        assert batch.drawCount() == 2;
        IntBuffer dst = IntBuffer.allocate(BindlessMdi.CMD_INTS * 2);
        batch.writeTo(dst);
        assert dst.limit() == 10;
        assert dst.get(0) == 60 && dst.get(5) == 120 && dst.get(7) == 60 && dst.get(8) == 40 && dst.get(9) == 1;

        // Vertex quad packing (64-bit handle split lo/hi + square index)
        int[] verts = new int[BindlessMdi.QUAD_VERTS * BindlessMdi.VERT_WORDS];
        long handle = 0x1234_5678_9ABC_DEF0L;
        BindlessMdi.packQuad(1f, 2f, 3f, 4f, 0.5f, 0f, 0f, 1f, 1f, 0xFF884422, handle, 99, verts, 0);
        assert Float.intBitsToFloat(verts[0]) == 1f && Float.intBitsToFloat(verts[1]) == 2f && Float.intBitsToFloat(verts[2]) == 0.5f;
        assert verts[5] == 0xFF884422;
        assert verts[6] == (int) handle && verts[7] == (int) (handle >>> 32);
        assert verts[8] == 99;
        // 3rd vertex (x1, y1)
        int v2 = BindlessMdi.VERT_WORDS * 2;
        assert Float.intBitsToFloat(verts[v2]) == 3f && Float.intBitsToFloat(verts[v2 + 1]) == 4f;

        BindlessMdi.init();
    }
}
