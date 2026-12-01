package vp.perf;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

public class ModelCacheTest {
  public static void main(String[] args) throws Exception {
    T.check(ModelCache.eligible("pack://a/b.png", "/x/models/a.obj") && !ModelCache.eligible("other://a", "/x/a.obj"), "other schemes are left alone");
    T.check(!ModelCache.eligible("pack://a", "/x/NearVegetation/a.obj") && !ModelCache.eligible("pack://a", "/x/pvnv/a.obj")
        && !ModelCache.eligible("pack://a.dds", "/x/a.obj"), "excluded paths and DDS art");
    T.check(ModelCache.stagingMib(0) == 16 && ModelCache.stagingMib(4) == 192, "staging cap by RAM tier");

    ModelCache.Staging st = new ModelCache.Staging(1 << 20, 2, 25_000);
    st.put("a", ByteBuffer.wrap("one".getBytes(StandardCharsets.UTF_8)), 0);
    st.put("b", ByteBuffer.wrap("two".getBytes(StandardCharsets.UTF_8)), 1);
    st.put("c", ByteBuffer.wrap("three".getBytes(StandardCharsets.UTF_8)), 2);
    T.check(st.take("a", 3) == null, "oldest entry dropped at the cap");
    T.check(new String(st.take("b", 3).array(), StandardCharsets.UTF_8).equals("two"), "staging put/take");
    T.check(st.take("b", 3) == null, "taking removes the entry");
    st.put("d", ByteBuffer.wrap("four".getBytes(StandardCharsets.UTF_8)), 10_000);
    T.check(st.take("d", 35_001) == null, "entry expired past 25 s");
    st.put("h", ByteBuffer.wrap(new byte[10]), 0);
    st.expire(6_000, true);
    T.check(st.take("h", 6_001) == null, "memory pressure expires at 5 s");
    st.put("i", ByteBuffer.wrap(new byte[400_000]), 7_000);
    st.put("j", ByteBuffer.wrap(new byte[400_000]), 8_000);
    st.expire(9_000, true);
    T.check(st.take("i", 9_001) == null, "pressure halves the stash");
    T.check(st.take("j", 9_001) != null, "fresher half kept");

    ModelCache.Shelf sh = new ModelCache.Shelf(2064, 2064, 32);
    int[] p0 = sh.place(100, 50);
    T.check(p0[0] == 0 && p0[1] == 0, "first placement at the corner");
    int[] p1 = sh.place(100, 40);
    T.check(p1[0] == 128, "32 px grain between placements");
    T.check(sh.place(3000, 10) == null, "too wide for the shelf");
    int[] p2 = sh.place(32, 2064);
    T.check(p2 != null, "tall thin fits");
    System.out.println("ModelCacheTest ok");
  }
}
