package pzbutter;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

final class VpModelCacheTest {
  static void run() throws Exception {
        Addons.VP.resetForTest();
    VpT.check(VpModelCache.eligible("pack://a/b.png", "/x/models/a.obj") && !VpModelCache.eligible("other://a", "/x/a.obj"), "other schemes are left alone");
    VpT.check(!VpModelCache.eligible("pack://a", "/x/NearVegetation/a.obj") && !VpModelCache.eligible("pack://a", "/x/pvnv/a.obj")
        && !VpModelCache.eligible("pack://a.dds", "/x/a.obj"), "excluded paths and DDS art");
    VpT.check(VpModelCache.stagingMib(0) == 16 && VpModelCache.stagingMib(4) == 192, "staging cap by RAM tier");

    VpModelCache.Staging st = new VpModelCache.Staging(1 << 20, 2, 25_000);
    st.put("a", ByteBuffer.wrap("one".getBytes(StandardCharsets.UTF_8)), 0);
    st.put("b", ByteBuffer.wrap("two".getBytes(StandardCharsets.UTF_8)), 1);
    st.put("c", ByteBuffer.wrap("three".getBytes(StandardCharsets.UTF_8)), 2);
    VpT.check(st.take("a", 3) == null, "oldest entry dropped at the cap");
    VpT.check(new String(st.take("b", 3).array(), StandardCharsets.UTF_8).equals("two"), "staging put/take");
    VpT.check(st.take("b", 3) == null, "taking removes the entry");
    st.put("d", ByteBuffer.wrap("four".getBytes(StandardCharsets.UTF_8)), 10_000);
    VpT.check(st.take("d", 35_001) == null, "entry expired past 25 s");
    st.put("h", ByteBuffer.wrap(new byte[10]), 0);
    st.expire(6_000, true);
    VpT.check(st.take("h", 6_001) == null, "memory pressure expires at 5 s");
    st.put("i", ByteBuffer.wrap(new byte[400_000]), 7_000);
    st.put("j", ByteBuffer.wrap(new byte[400_000]), 8_000);
    st.expire(9_000, true);
    VpT.check(st.take("i", 9_001) == null, "pressure halves the stash");
    VpT.check(st.take("j", 9_001) != null, "fresher half kept");

    // a stashed model comes back as it was put: the buffer has room for all of it
    VpModelCache.Payload in = new VpModelCache.Payload();
    in.flags = 5; in.texFormat = 1; in.texCap = 2; in.texW = 64; in.texH = 32; in.cropW = 60; in.cropH = 30;
    for (int i = 0; i < 3; i++) { in.vertCounts[i] = 3 - i; in.idxCounts[i] = 3; }
    in.allVerts = new float[6 * 9]; in.allIdx = new int[9];
    for (int i = 0; i < in.allVerts.length; i++) in.allVerts[i] = i * 0.5f;
    for (int i = 0; i < in.allIdx.length; i++) in.allIdx[i] = i;
    in.levels = new byte[][] {{1, 2, 3, 4}, {5, 6}, {7}, {}};
    ByteBuffer stash = VpModelCache.writePayload(in);
    VpModelCache.Payload back = VpModelCache.parsePayload(stash);
    VpT.check(!stash.hasRemaining() && back.flags == 5 && back.cropW == 60 && back.cropH == 30 && back.texW == 64 && back.texH == 32
        && java.util.Arrays.equals(back.allVerts, in.allVerts) && java.util.Arrays.equals(back.allIdx, in.allIdx)
        && java.util.Arrays.deepEquals(back.levels, in.levels), "payload round trip");

    VpModelCache.Shelf sh = new VpModelCache.Shelf(2064, 2064, 32);
    int[] p0 = sh.place(100, 50);
    VpT.check(p0[0] == 0 && p0[1] == 0, "first placement at the corner");
    int[] p1 = sh.place(100, 40);
    VpT.check(p1[0] == 128, "32 px grain between placements");
    VpT.check(sh.place(3000, 10) == null, "too wide for the shelf");
    int[] p2 = sh.place(32, 2064);
    VpT.check(p2 != null, "tall thin fits");
    System.out.println("ModelCacheTest ok");
  }

    private static String jarArg() { return System.getenv().getOrDefault("VPJAR", ""); }
}
